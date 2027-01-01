/* Private tinyalsa v2 PCM bridge for X8 Boot Lab.
 * Streams 16-bit PCM output from guest audioserver/ranchu HAL to the host's
 * AudioTrack via /run/user/1000/x8-audio-pcm FIFO without touching host ALSA. */
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define PCM_IN 0x10000000
#define FIFO_PATH "/run/user/1000/x8-audio-pcm"

struct pcm_config {
    unsigned int channels;
    unsigned int rate;
    unsigned int period_size;
    unsigned int period_count;
    int format;
    unsigned int start_threshold;
    unsigned int stop_threshold;
    unsigned int silence_threshold;
    unsigned int silence_size;
    int avail_min;
};

struct pcm {
    unsigned int channels;
    unsigned int rate;
    unsigned int bytes_per_frame;
    unsigned int flags;
    int fd;
};

struct mixer { int dummy; };
struct mixer_ctl { int dummy; };

static unsigned int sample_bytes(int fmt) {
    /* PCM_FORMAT_S16_LE=0, S32_LE=1, S8=2, S24_LE=3, S24_3LE=4 */
    switch (fmt) {
        case 2: return 1;
        case 4: return 3;
        case 1: case 3: return 4;
        default: return 2;
    }
}

struct pcm *pcm_open(unsigned int card, unsigned int device,
                     unsigned int flags, const struct pcm_config *config) {
    (void)card; (void)device;
    struct pcm *p = (struct pcm *)calloc(1, sizeof(*p));
    if (!p) return NULL;
    p->channels = (config && config->channels) ? config->channels : 2;
    p->rate = (config && config->rate) ? config->rate : 48000;
    p->bytes_per_frame = p->channels * sample_bytes(config ? config->format : 0);
    p->flags = flags;
    p->fd = -1;
    if (!(flags & PCM_IN)) {
        p->fd = open(FIFO_PATH, O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    }
    return p;
}

int pcm_is_ready(const struct pcm *pcm) {
    return pcm != NULL ? 1 : 0;
}

int pcm_prepare(struct pcm *pcm) {
    (void)pcm;
    return 0;
}

const char *pcm_get_error(const struct pcm *pcm) {
    (void)pcm;
    return "";
}

int pcm_writei(struct pcm *pcm, const void *data, unsigned int frame_count) {
    if (!pcm || !data || frame_count == 0) return 0;
    size_t bytes = (size_t)frame_count * pcm->bytes_per_frame;
    if (pcm->fd < 0) {
        pcm->fd = open(FIFO_PATH, O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    }
    if (pcm->fd >= 0) {
        const uint8_t *buf = (const uint8_t *)data;
        size_t off = 0;
        /* Back pressure from AudioTrack is normal. Bound the wait so Stop
         * and a stalled receiver cannot hang the guest mixer. */
        int waits = 0;
        while (off < bytes) {
            ssize_t w = write(pcm->fd, buf + off, bytes - off);
            if (w > 0) {
                off += (size_t)w;
            } else if (w < 0 && errno == EINTR) {
                continue;
            } else if (w < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                struct pollfd out = { .fd = pcm->fd, .events = POLLOUT };
                if (++waits <= 3 && poll(&out, 1, 12) > 0 && (out.revents & POLLOUT))
                    continue;
                break;
            } else {
                close(pcm->fd);
                pcm->fd = -1;
                break;
            }
        }
    } else {
        /* Pace AudioFlinger smoothly when host audio bridge is muted/not attached. */
        useconds_t us = (useconds_t)(((uint64_t)frame_count * 1000000ULL) / (pcm->rate ? pcm->rate : 48000));
        if (us > 0 && us < 200000) usleep(us);
    }
    return (int)frame_count;
}

int pcm_readi(struct pcm *pcm, void *data, unsigned int frame_count) {
    if (!pcm || !data || frame_count == 0) return 0;
    size_t bytes = (size_t)frame_count * pcm->bytes_per_frame;
    memset(data, 0, bytes);
    useconds_t us = (useconds_t)(((uint64_t)frame_count * 1000000ULL) / (pcm->rate ? pcm->rate : 48000));
    if (us > 0 && us < 200000) usleep(us);
    return (int)frame_count;
}

int pcm_close(struct pcm *pcm) {
    if (!pcm) return 0;
    if (pcm->fd >= 0) close(pcm->fd);
    free(pcm);
    return 0;
}

static struct mixer g_mixer = {1};
static struct mixer_ctl g_ctl = {1};

struct mixer *mixer_open(unsigned int card) { (void)card; return &g_mixer; }
void mixer_close(struct mixer *mixer) { (void)mixer; }
struct mixer_ctl *mixer_get_ctl_by_name(struct mixer *mixer, const char *name) {
    (void)mixer; (void)name;
    return &g_ctl;
}
unsigned int mixer_ctl_get_num_values(const struct mixer_ctl *ctl) { (void)ctl; return 2; }
int mixer_ctl_set_percent(struct mixer_ctl *ctl, unsigned int id, int percent) {
    (void)ctl; (void)id; (void)percent; return 0;
}
int mixer_ctl_set_value(struct mixer_ctl *ctl, unsigned int id, int value) {
    (void)ctl; (void)id; (void)value; return 0;
}
