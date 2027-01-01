package org.x8lab.boot;

import java.io.*;
import java.net.*;

/** Bionic's NUL-terminated getaddrinfo request and netd reply, ARM64 guest.
 * Header integers are network order. sockaddr family and scope are little endian. */
final class DnsReply {
    interface Resolver { InetAddress[] resolve(String host) throws IOException; }

    static boolean answer(String query, DataOutputStream out, Resolver resolver) throws IOException {
        String[] p = query.split(" ");
        if (p.length != 8 || !"getaddrinfo".equals(p[0]) || p[1].length()>253 ||
                !p[1].matches("[a-zA-Z0-9._:-]+")) return false;
        int port = "^".equals(p[2]) ? 0 : "https".equals(p[2]) ? 443 :
                "http".equals(p[2]) ? 80 : Integer.parseInt(p[2]);
        int flags=Math.max(0,Integer.parseInt(p[3])), family=Math.max(0,Integer.parseInt(p[4]));
        int kind=Math.max(0,Integer.parseInt(p[5])), protocol=Math.max(0,Integer.parseInt(p[6]));
        if (port<0 || port>65535 || kind>2 || (protocol!=0 && protocol!=6 && protocol!=17)) return false;
        boolean started=false;
        for (InetAddress address:resolver.resolve(p[1])) {
            byte[] ip=address.getAddress();
            int af=ip.length==4 ? 2 : 10;
            if (family!=0 && family!=af) continue;
            for (int type=1;type<=2;type++) {
                int proto=type==1 ? 6 : 17;
                if ((kind!=0 && kind!=type) || (protocol!=0 && protocol!=proto)) continue;
                if (!started) { out.writeBytes("222\0"); started=true; }
                out.writeInt(1);
                out.writeInt(flags);
                out.writeInt(af);
                out.writeInt(type);
                out.writeInt(proto);
                out.writeInt(af==2 ? 16 : 28);
                out.writeByte(af); out.writeByte(0); out.writeShort(port);
                if (af==10) out.writeInt(0);
                out.write(ip);
                if (af==2) out.writeLong(0);
                else out.writeInt(Integer.reverseBytes(((Inet6Address)address).getScopeId()));
                out.writeInt(0);
            }
        }
        if (started) out.writeInt(0);
        return started;
    }
}
