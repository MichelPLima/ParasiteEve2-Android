@ Native calls to code in another PSX image (the ARM version of
@ port/src/dispatch.s). ip holds the target's PlayStation address.
@
@ If a thunk to a native body is installed there, jump to it with the
@ caller's registers and stack untouched. Otherwise it is MIPS code: run it
@ in the interpreter with the caller's arguments and return its result.
    .syntax unified
    .arm
    .text

    .macro function name
    .globl \name
    .hidden \name
    .type \name, %function
\name:
    .endm

function pc_psx_dispatch
    push {r0-r3, ip, lr}
    mov r0, ip
    bl pc_thunk_at
    cmp r0, #0
    pop {r0-r3, ip, lr}
    bxne ip
    @ Fall through: ip = address.

@ Entry into a function run interpreted (PE2_INTERPRET).
function pc_interp_entry
    push {r0-r3}            @ the arguments, whole, below the stack's own
    mov r1, sp
    push {r4, lr}
    mov r0, ip
    bl pc_mips_call
    pop {r4, lr}
    add sp, sp, #16
    bx lr

@ Entry into a function under PE2_SHADOW: ip = its shadow slot.
function pc_shadow_entry
    push {r0-r3}
    mov r1, sp
    push {r4, lr}
    mov r0, ip
    bl pc_shadow_call
    pop {r4, lr}
    add sp, sp, #16
    bx lr

    .section .note.GNU-stack,"",%progbits
