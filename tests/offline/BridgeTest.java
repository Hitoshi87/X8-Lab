package org.x8lab.boot;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.io.*;
import java.util.Arrays;

public class BridgeTest {
    public static void main(String[] args) throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(bytes);
        DnsReply.Resolver resolve = h -> new InetAddress[] {
            InetAddress.getByAddress(new byte[]{(byte)192,0,2,1}),
            InetAddress.getByAddress(new byte[16]) };
        assert DnsReply.answer("getaddrinfo example.com 443 0 0 1 6 0",out,resolve);
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assert in.readInt()==0x32323200;
        for (int af:new int[]{2,10}) {
            assert in.readInt()==1 && in.readInt()==0;
            assert in.readInt()==af && in.readInt()==1 && in.readInt()==6;
            int length=in.readInt();
            assert length==(af==2 ? 16 : 28);
            assert in.readUnsignedShort()==af*256 && in.readUnsignedShort()==443;
            in.skipBytes(length-4);
            assert in.readInt()==0;
        }
        assert in.readInt()==0 && in.read()==-1;
        assert !DnsReply.answer("getaddrinfo example.com 65536 0 0 1 6 0",out,resolve);
        assert !DnsReply.answer("gethostbyname example.com",out,resolve);
        byte[] frame=new byte[12];
        Nv21.copyPlane(frame,4,2,0,ByteBuffer.wrap(new byte[]{1,2,3,4,0,5,6,7,8}),5,1);
        Nv21.copyPlane(frame,4,2,1,ByteBuffer.wrap(new byte[]{9,10,11,12},1,3),4,2);
        Nv21.copyPlane(frame,4,2,2,ByteBuffer.wrap(new byte[]{9,11}),2,1);
        assert Arrays.equals(frame,new byte[]{1,2,3,4,5,6,7,8,9,10,11,12});
        System.out.println("Guest DNS wire format and NV21 stride checks passed");
    }
}
