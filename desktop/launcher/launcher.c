/* Concha launcher.
 *
 * A tiny program that lives inside Concha.app. When you double-click the app,
 * macOS runs this, and this starts the Python menu-bar app from your project
 * folder. Messages from the app go to ~/Library/Logs/Concha.log.
 *
 * It stays running as the "parent" so macOS shows the permission prompts
 * (microphone, keyboard, accessibility) under the name Concha.
 */
#include <fcntl.h>
#include <libgen.h>
#include <limits.h>
#include <mach-o/dyld.h>
#include <signal.h>
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;
static pid_t child = 0;

static void pass_on(int sig) {  /* if we are told to stop, tell the app too */
    if (child > 0) kill(child, SIGTERM);
    (void)sig;
}

static void log_line(const char *logpath, const char *msg) {
    FILE *f = fopen(logpath, "a");
    if (f) { fprintf(f, "%s\n", msg); fclose(f); }
}

int main(void) {
    const char *home = getenv("HOME");
    char logpath[PATH_MAX];
    snprintf(logpath, sizeof logpath, "%s/Library/Logs/Concha.log", home ? home : "/tmp");

    /* Find Contents/Resources/project_path, next to this program. */
    char exe[PATH_MAX], real[PATH_MAX];
    uint32_t size = sizeof exe;
    if (_NSGetExecutablePath(exe, &size) != 0 || !realpath(exe, real)) return 1;
    char cfg[PATH_MAX];
    snprintf(cfg, sizeof cfg, "%s/../Resources/project_path", dirname(real));

    char project[PATH_MAX] = "";
    FILE *f = fopen(cfg, "r");
    if (!f || !fgets(project, sizeof project, f)) {
        log_line(logpath, "Concha: could not read the project folder path from the app.");
        return 1;
    }
    fclose(f);
    project[strcspn(project, "\r\n")] = 0;

    char py[PATH_MAX], script[PATH_MAX];
    snprintf(py, sizeof py, "%s/.venv/bin/python", project);
    snprintf(script, sizeof script, "%s/desktop/concha_menubar.py", project);
    if (access(py, X_OK) != 0 || access(script, R_OK) != 0) {
        char msg[PATH_MAX * 2];
        snprintf(msg, sizeof msg, "Concha: cannot find the project at %s (moved or deleted?). "
                 "Rebuild the app with desktop/build_launcher.sh.", project);
        log_line(logpath, msg);
        return 1;
    }
    if (chdir(project) != 0) return 1;

    setenv("PATH", "/usr/bin:/bin:/usr/sbin:/sbin", 1);
    setenv("PYTHONUNBUFFERED", "1", 1);

    posix_spawn_file_actions_t actions;
    posix_spawn_file_actions_init(&actions);
    posix_spawn_file_actions_addopen(&actions, 1, logpath, O_WRONLY | O_CREAT | O_APPEND, 0644);
    posix_spawn_file_actions_adddup2(&actions, 1, 2);

    char *argv[] = { py, script, NULL };
    signal(SIGTERM, pass_on);
    signal(SIGINT, pass_on);
    if (posix_spawn(&child, py, &actions, NULL, argv, environ) != 0) {
        log_line(logpath, "Concha: could not start Python.");
        return 1;
    }
    int status = 0;
    while (waitpid(child, &status, 0) < 0) { /* retry if interrupted */ }
    return WIFEXITED(status) ? WEXITSTATUS(status) : 1;
}
