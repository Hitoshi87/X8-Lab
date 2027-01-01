package org.x8lab.boot;

import java.nio.ByteBuffer;

final class Nv21 {
    // YUV_420_888 planes may be padded or interleaved. NV21 requires Y followed by VU.
    static void copyPlane(byte[] out,int width,int height,int plane,ByteBuffer src,int rowStride,int pixelStride) {
        int columns=plane==0 ? width : width/2, rows=plane==0 ? height : height/2;
        int base=plane==0 ? 0 : width*height+(plane==1 ? 1 : 0);
        int step=plane==0 ? 1 : 2;
        for (int row=0;row<rows;row++) {
            int offset=src.position()+row*rowStride;
            for (int col=0;col<columns;col++)
                out[base+row*width+col*step]=src.get(offset+col*pixelStride);
        }
    }
}
