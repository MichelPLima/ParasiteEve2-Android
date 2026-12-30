/* The one Win32 call port/src/boot.c makes (its debugging entries' pool). */
#ifndef PE2_ANDROID_WINDOWS_H
#define PE2_ANDROID_WINDOWS_H
#include <sys/mman.h>
#define MEM_RESERVE 0
#define MEM_COMMIT 0
#define PAGE_EXECUTE_READWRITE (PROT_READ | PROT_WRITE | PROT_EXEC)
static inline void* VirtualAlloc(void* at, unsigned long size, int type, int prot)
{
    (void)type;
    void* p = mmap(at, size, prot, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    return p == MAP_FAILED ? 0 : p;
}
#endif
