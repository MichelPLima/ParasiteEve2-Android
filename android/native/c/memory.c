/* Identity-mapped PSX memory on Android. See pc/memory.h.
 *
 * Android never lets a process map the first 32 KiB, and its Java heap
 * reserves the scratchpad's console address in a 32-bit process: the
 * scratchpad is at PC_PSX_SPAD_BASE instead (build_game_arm.py moves the
 * game's constants there), and accesses below the low mirror are emulated
 * by crash.c. */
#include "pc/memory.h"

#include <errno.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

#define LOW_MIRROR_START 0x00010000u

#ifndef MAP_FIXED_NOREPLACE
#define MAP_FIXED_NOREPLACE 0x100000
#endif

unsigned pc_memory_mirrors;

/* Maps exactly at `at`, or fails: never over something already there. (A
 * kernel without MAP_FIXED_NOREPLACE takes the address as a hint.) */
static int map_at(uintptr_t at, size_t size, int prot, int flags, int fd, off_t offset)
{
    void* p = mmap((void*)at, size, prot, flags | MAP_FIXED_NOREPLACE, fd, offset);
    if (p == (void*)at)
        return 0;
    int err = p == MAP_FAILED ? errno : EEXIST;
    if (p != MAP_FAILED)
        munmap(p, size);
    fprintf(stderr, "pe2: memory: 0x%08lX (%lu KB) not available: %s\n", (unsigned long)at,
            (unsigned long)size / 1024, strerror(err));
    return -1;
}

/* What holds the addresses the game needs, for the log. */
static void show_neighbours(void)
{
    FILE* f = fopen("/proc/self/maps", "r");
    char line[256];
    while (f && fgets(line, sizeof line, f)) {
        unsigned long a = 0, b = 0;
        if (sscanf(line, "%lx-%lx", &a, &b) == 2 &&
            ((a < 0x81000000ul && b > 0x7F000000ul) || a < 0x00200000ul))
            fprintf(stderr, "pe2: memory: %s", line);
    }
    if (f)
        fclose(f);
}

int pc_memory_init(void)
{
    const int rwx = PROT_READ | PROT_WRITE | PROT_EXEC;
    int fd = (int)syscall(__NR_memfd_create, "psx-ram", 1u /* MFD_CLOEXEC */);
    if (fd >= 0 && ftruncate(fd, PC_PSX_RAM_SIZE) != 0) {
        close(fd);
        fd = -1;
    }
    int shared = fd >= 0 && map_at(PC_PSX_RAM_BASE, PC_PSX_RAM_SIZE, rwx, MAP_SHARED, fd, 0) == 0;
    if (!shared && map_at(PC_PSX_RAM_BASE, PC_PSX_RAM_SIZE, rwx, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0) != 0) {
        show_neighbours();
        return -1;
    }
    if (shared) {
        const int rw = PROT_READ | PROT_WRITE;
        if (map_at(PC_PSX_KSEG1_BASE, PC_PSX_RAM_SIZE, rw, MAP_SHARED, fd, 0) == 0)
            pc_memory_mirrors |= PC_MIRROR_KSEG1;
        /* For Google's ARM translator (the PC emulator's), which cannot pass
         * the faults below the mirror on: with vm.mmap_min_addr at 0. */
        if (getenv("PE2_MAP_ZERO"))
            fprintf(stderr, "[mem] addresses from 0: %s\n", map_at(0, LOW_MIRROR_START, rw, MAP_SHARED, fd, 0) == 0 ? "mapped" : "refused");
        if (map_at(LOW_MIRROR_START, PC_PSX_RAM_SIZE - LOW_MIRROR_START, rw, MAP_SHARED, fd, LOW_MIRROR_START) == 0)
            pc_memory_mirrors |= PC_MIRROR_KUSEG;
    } else {
        fprintf(stderr, "pe2: memory: no shared mapping; the RAM's mirrors are emulated\n");
    }
    if (fd >= 0)
        close(fd);
    if (map_at(PC_PSX_SPAD_BASE, 0x1000, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0) != 0 ||
        map_at(PC_ISLANDS_BASE, PC_ISLANDS_SIZE, rwx, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0) != 0) {
        show_neighbours();
        return -2;
    }
    return 0;
}

/* ---- thunks -------------------------------------------------------------- */

/* A thunk is one ARM branch (the images' fingerprints leave five bytes of
 * each function out, and an ARM jump to any address takes eight), to an
 * island within its reach that goes on to the native body. */
#define ISLANDS (PC_ISLANDS_SIZE / 8u)

uint32_t pc_arm_branch(uint32_t at, void (*native)(void))
{
    uint32_t* islands = (uint32_t*)(uintptr_t)PC_ISLANDS_BASE;
    uint32_t want = (uint32_t)(uintptr_t)native;
    uint32_t i = (want >> 2) * 2654435761u >> 16;
    for (uint32_t tries = 0; tries < ISLANDS; tries++, i++) {
        uint32_t* e = islands + 2 * (i & (ISLANDS - 1));
        if (e[0] == 0) {
            e[1] = want;
            e[0] = 0xE51FF004u; /* ldr pc, [pc, #-4] */
            __builtin___clear_cache((char*)e, (char*)(e + 2));
        }
        if (e[1] == want) {
            int32_t rel = (int32_t)((uint32_t)(uintptr_t)e - (at + 8));
            return 0xEA000000u | (((uint32_t)rel >> 2) & 0x00FFFFFFu); /* b island */
        }
    }
    fprintf(stderr, "pe2: out of thunk islands\n");
    return 0xE7F000F0u; /* udf */
}

/* Debugging entries (PE2_INTERPRET, PE2_SHADOW): ip = value; jump. */
void pc_arm_entry(uint8_t* at, uint32_t value, void (*target)(void))
{
    uint32_t code[4] = {0xE59FC000u /* ldr ip, [pc] */, 0xE59FF000u /* ldr pc, [pc] */, value,
                        (uint32_t)(uintptr_t)target};
    memcpy(at, code, sizeof code);
    __builtin___clear_cache((char*)at, (char*)at + sizeof code);
}

/* Bionic has no __clear_cache to link with, and the compiler calls it. */
__attribute__((visibility("hidden"))) void __clear_cache(void* from, void* to)
{
    syscall(0xF0002 /* __ARM_NR_cacheflush */, from, to, 0);
}
