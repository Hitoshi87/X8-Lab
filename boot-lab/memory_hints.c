/* Disposable guest. There is no separate low-memory manager. Consume
 * framework hints on init's private socket; never read or signal any PID. */
#include <arpa/inet.h>
#include <stdint.h>
#include <stdlib.h>
#include <sys/socket.h>
#include <unistd.h>

int main(void) {
    const char *value=getenv("ANDROID_SOCKET_lmkd");
    if (!value) return 1;
    char *end=NULL;
    long fd=strtol(value,&end,10);
    if (*end || fd<3 || fd>65535 || listen((int)fd,2)) return 2;
    for (;;) {
        int client=accept((int)fd,NULL,NULL);
        if (client<0) return 3;
        uint32_t message[128];
        while (recv(client,message,sizeof(message),0)>=(ssize_t)sizeof(uint32_t)) {
            if (ntohl(message[0])==4) { /* LMK_GETKILLCNT */
                const uint32_t reply[]={message[0],0};
                if (send(client,reply,sizeof(reply),MSG_NOSIGNAL)<0) break;
            }
        }
        close(client);
    }
}
