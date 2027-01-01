/* Project-built synthetic process used to validate the bounded X8 Lab runner.
 * It does not implement Binder or servicemanager. In wait mode it stays alive
 * until SIGTERM/SIGINT, handles that signal, flushes a marker and exits 0.
 * --exit CODE --delay-ms N exits by itself; --ignore-term exercises SIGKILL.
 */
#define _POSIX_C_SOURCE 200809L
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static volatile sig_atomic_t stop_requested = 0;
static volatile sig_atomic_t ignore_term = 0;

static void on_signal(int signal_number) {
    if (!ignore_term) stop_requested = signal_number;
}

static void sleep_ms(long milliseconds) {
    struct timespec remaining;
    remaining.tv_sec = milliseconds / 1000;
    remaining.tv_nsec = (milliseconds % 1000) * 1000000L;
    while (nanosleep(&remaining, &remaining) != 0 && errno == EINTR) {
        /* Finish the requested delay even if a handled signal interrupted it. */
    }
}

static int parse_int(const char* text, const char* option) {
    char* end = NULL;
    errno = 0;
    long value = strtol(text, &end, 10);
    if (errno || !end || *end || value < 0 || value > 255) {
        fprintf(stderr, "sm_probe: invalid %s value: %s\n", option, text);
        exit(2);
    }
    return (int)value;
}

int main(int argc, char** argv) {
    int exit_requested = 0;
    int exit_code = 0;
    long delay_ms = 0;
    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--wait") == 0) {
            exit_requested = 0;
        } else if (strcmp(argv[i], "--exit") == 0 && i + 1 < argc) {
            exit_requested = 1;
            exit_code = parse_int(argv[++i], "--exit");
        } else if (strcmp(argv[i], "--delay-ms") == 0 && i + 1 < argc) {
            delay_ms = parse_int(argv[++i], "--delay-ms");
        } else if (strcmp(argv[i], "--ignore-term") == 0) {
            ignore_term = 1;
        } else {
            fprintf(stderr, "usage: sm_probe [--wait] [--exit CODE] [--delay-ms N] [--ignore-term]\n");
            return 2;
        }
    }
    struct sigaction action;
    memset(&action, 0, sizeof action);
    action.sa_handler = on_signal;
    sigemptyset(&action.sa_mask);
    if (sigaction(SIGTERM, &action, NULL) != 0 || sigaction(SIGINT, &action, NULL) != 0) {
        perror("sigaction");
        return 2;
    }
    if (exit_requested) {
        printf("SYNTHETIC_READY pid=%ld mode=exit\n", (long)getpid());
        fflush(stdout);
        sleep_ms(delay_ms);
        printf("SYNTHETIC_EXIT code=%d\n", exit_code);
        fflush(stdout);
        return exit_code;
    }
    printf("SYNTHETIC_READY pid=%ld mode=wait\n", (long)getpid());
    fflush(stdout);
    while (!stop_requested) sleep_ms(100);
    printf("SYNTHETIC_STOP signal=%d code=0\n", (int)stop_requested);
    fflush(stdout);
    return 0;
}
