/* Keep the Supermicro (ATEN) iKVM viewer open when macOS denies keyboard access.
 * The viewer reads the keyboard lock lights through IOKit and calls exit(1) if that fails.
 * This Java VM agent makes the viewer library see no keyboard in that case, which it handles.
 */
#include <CoreFoundation/CoreFoundation.h>
#include <IOKit/IOKitLib.h>
#include <IOKit/hidsystem/IOHIDLib.h>
#include <mach-o/dyld.h>
#include <mach-o/loader.h>
#include <mach-o/nlist.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

/* Never asks for permission: only an existing Input Monitoring grant counts. */
static io_service_t permitted_service(mach_port_t port, CFDictionaryRef matching) {
    if (IOHIDCheckAccess(kIOHIDRequestTypeListenEvent) == kIOHIDAccessTypeGranted) {
        return IOServiceGetMatchingService(port, matching);
    }
    if (matching) CFRelease(matching); /* The real call consumes this reference. */
    return IO_OBJECT_NULL;
}

static void image_added(const struct mach_header *header, intptr_t slide) {
    if (header->magic != MH_MAGIC_64 || header->cputype != CPU_TYPE_X86_64) return;
    const struct mach_header_64 *image = (const struct mach_header_64 *)header;
    const struct load_command *first = (const struct load_command *)(image + 1);
    const struct load_command *command = first;
    const struct segment_command_64 *linkedit = NULL;
    const struct symtab_command *symtab = NULL;
    const struct dysymtab_command *dysymtab = NULL;
    bool is_viewer = false;
    for (uint32_t i = 0; i < image->ncmds; i++) {
        if (command->cmd == LC_ID_DYLIB) {
            const struct dylib_command *id = (const struct dylib_command *)command;
            is_viewer = strcmp((const char *)id + id->dylib.name.offset, "libiKVM64.jnilib") == 0;
        } else if (command->cmd == LC_SEGMENT_64) {
            const struct segment_command_64 *segment = (const struct segment_command_64 *)command;
            if (strcmp(segment->segname, SEG_LINKEDIT) == 0) linkedit = segment;
        } else if (command->cmd == LC_SYMTAB) {
            symtab = (const struct symtab_command *)command;
        } else if (command->cmd == LC_DYSYMTAB) {
            dysymtab = (const struct dysymtab_command *)command;
        }
        command = (const struct load_command *)((const char *)command + command->cmdsize);
    }
    if (!is_viewer || !linkedit || !symtab || !dysymtab) return;

    const char *base = (const char *)(uintptr_t)(linkedit->vmaddr + (uint64_t)slide - linkedit->fileoff);
    const struct nlist_64 *symbols = (const struct nlist_64 *)(base + symtab->symoff);
    const char *names = base + symtab->stroff;
    const uint32_t *indirect = (const uint32_t *)(base + dysymtab->indirectsymoff);

    /* Other vendors use the same library name; this function exists only in the ATEN one. */
    bool is_aten = false;
    for (uint32_t i = 0; i < symtab->nsyms && !is_aten; i++) {
        is_aten = (symbols[i].n_type & N_TYPE) == N_SECT
            && strcmp(names + symbols[i].n_un.n_strx, "_find_led_cookies") == 0;
    }
    if (!is_aten) return;

    bool applied = false;
    command = first;
    for (uint32_t i = 0; i < image->ncmds; i++) {
        const struct segment_command_64 *segment = (const struct segment_command_64 *)command;
        if (command->cmd == LC_SEGMENT_64 && strcmp(segment->segname, SEG_DATA) == 0) {
            const struct section_64 *section = (const struct section_64 *)(segment + 1);
            for (uint32_t s = 0; s < segment->nsects; s++, section++) {
                uint32_t type = section->flags & SECTION_TYPE;
                if (type != S_LAZY_SYMBOL_POINTERS && type != S_NON_LAZY_SYMBOL_POINTERS) continue;
                void **slots = (void **)(uintptr_t)(section->addr + (uint64_t)slide);
                for (uint64_t n = 0; n < section->size / sizeof(void *); n++) {
                    uint32_t symbol = indirect[section->reserved1 + n];
                    if (symbol & (INDIRECT_SYMBOL_LOCAL | INDIRECT_SYMBOL_ABS)) continue;
                    if (symbol >= symtab->nsyms) continue;
                    if (strcmp(names + symbols[symbol].n_un.n_strx, "_IOServiceGetMatchingService") != 0) continue;
                    __atomic_store_n(&slots[n], (void *)permitted_service, __ATOMIC_RELEASE);
                    applied = true;
                }
            }
        }
        command = (const struct load_command *)((const char *)command + command->cmdsize);
    }
    fputs(applied ? "Supermicro keyboard compatibility fix applied.\n"
                  : "Supermicro keyboard compatibility fix: unrecognized viewer build; skipped.\n", stderr);
}

/* Java 8 calls this on startup for an -agentpath library. */
__attribute__((visibility("default")))
int Agent_OnLoad(void *vm, char *options, void *reserved) {
    (void)vm;
    (void)options;
    (void)reserved;
    _dyld_register_func_for_add_image(image_added);
    return 0;
}
