/*
 * Faults on Android: accesses to the start of the address space, which the
 * PlayStation mirrors to RAM and Android never maps, are carried out against
 * the RAM (as crates/pe2-host/src/runtime/lowmem.rs does on Windows); any
 * other fault is reported in the log before Android ends the process.
 */
#include <dlfcn.h>
#include <link.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/ucontext.h>
#include <unistd.h>

#include "pc/memory.h"
#include "pc/runtime.h"

void pc_log_drain(void);

/* gfx.rs: the file a crash leaves while Vulkan is being opened (UTF-8). */
char pc_gfx_crash_marker[520];

/* ---- the low addresses ----------------------------------------------------- */

static int low(uint32_t a) { return a < PC_PSX_RAM_SIZE; }

static uint8_t* host(uint32_t a) { return (uint8_t*)(uintptr_t)(low(a) ? a + PC_PSX_RAM_BASE : a); }

static uint32_t get(uint32_t a, unsigned size)
{
    uint32_t v = 0;
    memcpy(&v, host(a), size);
    return v;
}

static void put(uint32_t a, unsigned size, uint32_t v) { memcpy(host(a), &v, size); }

/* An immediate-shifted register operand, as loads and stores take. */
static uint32_t shifted(const uint32_t* r, uint32_t insn, uint32_t cpsr)
{
    uint32_t v = r[insn & 15], n = (insn >> 7) & 31;
    switch ((insn >> 5) & 3) {
    case 0: return v << n;
    case 1: return n ? v >> n : 0;
    case 2: return (uint32_t)((int32_t)v >> (n ? n : 31));
    default: return n ? (v >> n) | (v << (32 - n)) : ((cpsr >> 29 & 1) << 31) | (v >> 1);
    }
}

/* Carries out the ARM load or store at the fault; 0 when it is none of
 * those the compiler makes from C. */
static int emulate(mcontext_t* m)
{
    if (m->arm_cpsr & (1u << 5)) /* Thumb: the system's code, not the game's */
        return 0;
    uint32_t* r = (uint32_t*)&m->arm_r0; /* r0-r10, fp, ip, sp, lr, pc in order */
    const uint32_t pc = r[15], insn = *(const uint32_t*)(uintptr_t)pc;
    const unsigned rn = (insn >> 16) & 15, rd = (insn >> 12) & 15;
    const int pre = insn >> 24 & 1, up = insn >> 23 & 1, wb = insn >> 21 & 1, load = insn >> 20 & 1;
    uint32_t base = rn == 15 ? pc + 8 : r[rn];
    if ((insn >> 28) == 15)
        return 0;

    if ((insn & 0x0E000000u) == 0x08000000u) { /* ldm, stm */
        uint32_t list = insn & 0xFFFFu, n = (uint32_t)__builtin_popcount(list);
        uint32_t a = up ? base + (pre ? 4 : 0) : base - 4 * n + (pre ? 0 : 4);
        if (list >> 15 || (insn >> 22 & 1))
            return 0;
        uint32_t end = up ? base + 4 * n : base - 4 * n;
        for (unsigned i = 0; i < 15; i++) {
            if (!(list >> i & 1))
                continue;
            if (load)
                r[i] = get(a, 4);
            else
                put(a, 4, r[i]);
            a += 4;
        }
        if (wb && !(load && (list >> rn & 1)))
            r[rn] = end;
        r[15] = pc + 4;
        return 1;
    }

    uint32_t offset;
    unsigned size;
    int sign = 0, both = 0, is_load = load;
    if ((insn & 0x0C000000u) == 0x04000000u) { /* ldr, str, ldrb, strb */
        if ((insn >> 25 & 1) && (insn >> 4 & 1))
            return 0;
        offset = insn >> 25 & 1 ? shifted(r, insn, m->arm_cpsr) : insn & 0xFFFu;
        size = insn >> 22 & 1 ? 1 : 4;
    } else if ((insn & 0x0E000090u) == 0x00000090u && (insn & 0x60u)) { /* halves, signed, pairs */
        offset = insn >> 22 & 1 ? (insn >> 4 & 0xF0u) | (insn & 15) : r[insn & 15];
        unsigned op = insn >> 5 & 3;
        if (load) {
            size = op == 2 ? 1 : 2;
            sign = op != 1;
        } else if (op == 1) {
            size = 2;
        } else {
            size = 4;
            both = 1;
            is_load = op == 2;
        }
    } else {
        return 0;
    }
    uint32_t moved = up ? base + offset : base - offset, a = pre ? moved : base;
    if (rd == 15 || (both && rd >= 13))
        return 0;
    if (is_load) {
        uint32_t v = get(a, size), v2 = both ? get(a + 4, 4) : 0;
        if (!pre || wb)
            r[rn] = moved;
        r[rd] = !sign ? v : size == 1 ? (uint32_t)(int8_t)v : (uint32_t)(int16_t)v;
        if (both)
            r[rd + 1] = v2;
    } else {
        put(a, size, r[rd]);
        if (both)
            put(a + 4, 4, r[rd + 1]);
        if (!pre || wb)
            r[rn] = moved;
    }
    r[15] = pc + 4;
    return 1;
}

/* The compiler's own copies (structures) go through these rather than the C
 * library, whose code the handler cannot carry out: from or to the low
 * addresses they are done against the RAM. Everything else is the
 * library's. */
/* Through pointers the compiler cannot see: it turns a plain memmove() into
 * __aeabi_memmove(), which would be these functions calling themselves. */
static void* (*const volatile libc_memmove)(void*, const void*, size_t) = memmove;
static void* (*const volatile libc_memset)(void*, int, size_t) = memset;

static void* copy(void* dst, const void* src, size_t n)
{
    uint32_t d = (uint32_t)(uintptr_t)dst, s = (uint32_t)(uintptr_t)src;
    if (__builtin_expect(low(d) || low(s), 0))
        libc_memmove(host(d), host(s), n);
    else
        libc_memmove(dst, src, n);
    return dst;
}
#define HIDDEN __attribute__((visibility("hidden")))
HIDDEN void __aeabi_memcpy(void* d, const void* s, size_t n) { copy(d, s, n); }
HIDDEN void __aeabi_memcpy4(void* d, const void* s, size_t n) { copy(d, s, n); }
HIDDEN void __aeabi_memcpy8(void* d, const void* s, size_t n) { copy(d, s, n); }
HIDDEN void __aeabi_memmove(void* d, const void* s, size_t n) { copy(d, s, n); }
HIDDEN void __aeabi_memmove4(void* d, const void* s, size_t n) { copy(d, s, n); }
HIDDEN void __aeabi_memmove8(void* d, const void* s, size_t n) { copy(d, s, n); }

static void fill(void* dst, size_t n, int c)
{
    uint32_t d = (uint32_t)(uintptr_t)dst;
    libc_memset(low(d) ? (void*)host(d) : dst, c, n);
}
HIDDEN void __aeabi_memset(void* d, size_t n, int c) { fill(d, n, c); }
HIDDEN void __aeabi_memset4(void* d, size_t n, int c) { fill(d, n, c); }
HIDDEN void __aeabi_memset8(void* d, size_t n, int c) { fill(d, n, c); }
HIDDEN void __aeabi_memclr(void* d, size_t n) { fill(d, n, 0); }
HIDDEN void __aeabi_memclr4(void* d, size_t n) { fill(d, n, 0); }
HIDDEN void __aeabi_memclr8(void* d, size_t n) { fill(d, n, 0); }

/* ---- the report ------------------------------------------------------------- */

static struct sigaction before[NSIG];

static void where(const char* what, uint32_t address)
{
    Dl_info info;
    if (dladdr((void*)(uintptr_t)address, &info) && info.dli_fname) {
        const char* name = strrchr(info.dli_fname, '/');
        fprintf(stderr, "[crash] %s 0x%08X (%s+0x%X%s%s)\n", what, address, name ? name + 1 : info.dli_fname,
                address - (uint32_t)(uintptr_t)info.dli_fbase, info.dli_sname ? " " : "",
                info.dli_sname ? info.dli_sname : "");
    } else {
        fprintf(stderr, "[crash] %s 0x%08X\n", what, address);
    }
}

static void on_fault(int sig, siginfo_t* info, void* context)
{
    mcontext_t* m = &((ucontext_t*)context)->uc_mcontext;
    uint32_t address = (uint32_t)(uintptr_t)info->si_addr;
    if (sig == SIGSEGV && low(address) && emulate(m))
        return;

    static volatile int reported;
    if (!__atomic_exchange_n(&reported, 1, __ATOMIC_SEQ_CST)) {
        const uint32_t* r = (const uint32_t*)&m->arm_r0;
        fprintf(stderr, "[crash] signal %d (%s), address 0x%08X, thread %d\n", sig, strsignal(sig), address, gettid());
        where("pc", r[15]);
        where("lr", r[14]);
        for (int i = 0; i < 16; i += 4)
            fprintf(stderr, "[crash] r%-2d %08X %08X %08X %08X\n", i, r[i], r[i + 1], r[i + 2], r[i + 3]);
        /* The game's frames keep their frame pointers: fp -> {fp, lr}. */
        uint32_t fp = r[11];
        for (int i = 0; i < 24 && fp > r[13] && fp - r[13] < 0x100000u && !(fp & 3); i++) {
            const uint32_t* f = (const uint32_t*)(uintptr_t)fp;
            where("from", f[1]);
            if (f[0] <= fp)
                break;
            fp = f[0];
        }
        if (pc_gfx_crash_marker[0]) {
            Dl_info lib;
            FILE* f = fopen(pc_gfx_crash_marker, "w");
            if (f) {
                fprintf(f, "%s\n", dladdr((void*)(uintptr_t)r[15], &lib) && lib.dli_fname ? lib.dli_fname : "?");
                fclose(f);
            }
        }
        fflush(stderr);
        pc_log_drain();
    }
    /* Android's own handler next: the fault happens again under it. */
    sigaction(sig, &before[sig], NULL);
}

void pc_crash_handler_install(void)
{
    static const int signals[] = {SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGTRAP, SIGABRT};
    struct sigaction action;
    memset(&action, 0, sizeof action);
    action.sa_sigaction = on_fault;
    action.sa_flags = SA_SIGINFO | SA_ONSTACK | SA_NODEFER;
    for (unsigned i = 0; i < sizeof signals / sizeof signals[0]; i++)
        sigaction(signals[i], &action, &before[signals[i]]);
}

/* ---- stopping the game thread ------------------------------------------------ */

/* What SuspendThread and ResumeThread do on Windows for irq.rs: the game
 * thread stops wherever it is (inside a signal handler) and goes on when
 * every suspension has been taken back. */
#include <errno.h>
#include <pthread.h>
#include <semaphore.h>

static pthread_t game;
static sem_t stopped, go;
static pthread_mutex_t suspend_lock = PTHREAD_MUTEX_INITIALIZER;
static unsigned suspensions;

/* Where the game thread was when it stopped, and this library's addresses. */
static volatile uint32_t stopped_at;
static uint32_t library_start, library_end;
static uint32_t flush; /* the system's cacheflush: slow, and takes no lock */

static int find_library(struct dl_phdr_info* info, size_t size, void* unused)
{
    (void)size, (void)unused;
    uint32_t start = UINT32_MAX, end = 0, self = (uint32_t)(uintptr_t)find_library;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr)* p = &info->dlpi_phdr[i];
        if (p->p_type != PT_LOAD)
            continue;
        uint32_t from = info->dlpi_addr + p->p_vaddr;
        if (from < start)
            start = from;
        if (from + p->p_memsz > end)
            end = from + p->p_memsz;
    }
    if (self < start || self >= end)
        return 0;
    library_start = start;
    library_end = end;
    return 1;
}

/* Whether the stopped game thread is in the game's code or this library's.
 * In the system's (malloc, pthread_create) it may hold a lock that whoever
 * stopped it needs next. */
int pc_suspended_in_own_code(void)
{
    uint32_t pc = stopped_at;
    return (pc >= library_start && pc < library_end) || (pc >= 0x7F800000u && pc < 0xC0000000u) || low(pc) ||
           (flush && pc - flush < 0x80u);
}

static void on_suspend(int sig, siginfo_t* info, void* context)
{
    (void)sig, (void)info;
    int saved = errno;
    stopped_at = ((ucontext_t*)context)->uc_mcontext.arm_pc;
    sem_post(&stopped);
    while (sem_wait(&go) != 0 && errno == EINTR) {
    }
    errno = saved;
}

#define SUSPEND_SIGNAL (SIGRTMIN + 4)

/* On the game thread, once. */
void pc_suspend_init(void)
{
    struct sigaction action;
    memset(&action, 0, sizeof action);
    dl_iterate_phdr(find_library, NULL);
    flush = (uint32_t)(uintptr_t)dlsym(RTLD_DEFAULT, "cacheflush") & ~1u;
    action.sa_sigaction = on_suspend;
    action.sa_flags = SA_RESTART | SA_SIGINFO;
    sem_init(&stopped, 0, 0);
    sem_init(&go, 0, 0);
    sigaction(SUSPEND_SIGNAL, &action, NULL);
    sigset_t set;
    sigemptyset(&set);
    sigaddset(&set, SUSPEND_SIGNAL);
    pthread_sigmask(SIG_UNBLOCK, &set, NULL);
    game = pthread_self();
}

/* Returns once the game thread has stopped. */
void pc_suspend_game(void)
{
    pthread_mutex_lock(&suspend_lock);
    if (suspensions++ == 0 && pthread_kill(game, SUSPEND_SIGNAL) == 0) {
        while (sem_wait(&stopped) != 0 && errno == EINTR) {
        }
    }
    pthread_mutex_unlock(&suspend_lock);
}

void pc_resume_game(void)
{
    pthread_mutex_lock(&suspend_lock);
    if (suspensions > 0 && --suspensions == 0)
        sem_post(&go);
    pthread_mutex_unlock(&suspend_lock);
}
