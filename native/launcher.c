/*
 * Main program of KVMFuse.app. macOS treats an app whose main program is a shell script as an unknown
 * kind of app, which also ranks it low in Spotlight, so this small native program starts Java instead.
 */
#include <limits.h>
#include <mach-o/dyld.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define JAVA "/Library/Internet Plug-Ins/JavaAppletPlugin.plugin/Contents/Home/bin/java"

int main(void) {
    char raw[PATH_MAX], contents[PATH_MAX];
    uint32_t size = sizeof raw;
    if (_NSGetExecutablePath(raw, &size) != 0 || realpath(raw, contents) == NULL) return 1;
    for (int level = 0; level < 2; level++) {  /* Contents/MacOS/iKVM -> Contents */
        char *slash = strrchr(contents, '/');
        if (slash == NULL) return 1;
        *slash = '\0';
    }
    unsetenv("JAVA_TOOL_OPTIONS");
    unsetenv("_JAVA_OPTIONS");
    unsetenv("JDK_JAVA_OPTIONS");

    char agent[PATH_MAX + 64], icon[PATH_MAX + 64], jar[PATH_MAX + 64];
    /* Java 8 misreads the Retina scale on current macOS; the agent corrects it so the window is sharp. */
    snprintf(agent, sizeof agent, "-agentpath:%s/Resources/retina-fix.dylib", contents);
    snprintf(icon, sizeof icon, "-Xdock:icon=%s/Resources/KVMFuse.icns", contents);
    snprintf(jar, sizeof jar, "%s/Resources/iKVM.jar", contents);
    execl("/usr/bin/arch", "arch", "-x86_64", JAVA, agent, "-Xdock:name=KVMFuse", icon, "-jar", jar, "--gui", (char *) NULL);
    perror("KVMFuse could not start Java");
    return 1;
}
