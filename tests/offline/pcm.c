/* Simulate a temporarily full AudioTrack pipe without Android or sound output. */
#include <assert.h>
#include <pthread.h>
#include <stdio.h>
#include "../../boot-lab/x8_tinyalsa.c"

static int fds[2];
static void *drain(void *unused) {
    (void)unused;
    usleep(5000);
    char buf[4096];
    ssize_t n;
    size_t count=0;
    while ((n=read(fds[0],buf,sizeof(buf)))>0) count+=(size_t)n;
    return (void *)(uintptr_t)count;
}

int main(void) {
    assert(!pipe(fds));
    assert(fcntl(fds[1],F_SETFL,O_NONBLOCK)==0);
    char block[4096]={0};
    size_t fill=0;
    ssize_t n;
    while ((n=write(fds[1],block,sizeof(block)))>0) fill+=(size_t)n;
    assert(errno==EAGAIN);
    pthread_t reader;
    assert(!pthread_create(&reader,NULL,drain,NULL));
    struct pcm audio={.fd=fds[1],.bytes_per_frame=4,.rate=48000};
    assert(pcm_writei(&audio,block,1024)==1024);
    close(fds[1]);
    void *total;
    assert(!pthread_join(reader,&total));
    close(fds[0]);
    assert((uintptr_t)total==fill+sizeof(block));
    puts("PCM back pressure check passed");
}
