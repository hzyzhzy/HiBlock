package com.hzy.aidstudio.client.texture;

/**
 * 后端返回的不透明槽位句柄。texture 是物理纹理对象号（GL 纹理名或内存后端的页号），layer 是数组层号；
 * 渲染只读取这两个数，不反查内部表。
 */
public record GpuSlot(int handle, int texture, int layer, int width, int height, long bytes) {
    public GpuSlot {
        if (handle <= 0 || texture < 0 || layer < 0 || width <= 0 || height <= 0) {
            throw new IllegalArgumentException("非法 GpuSlot");
        }
        if (bytes != (long) width * height * TextureProtocol.RGBA_BYTES) {
            throw new IllegalArgumentException("GpuSlot 字节数应为 width*height*4");
        }
    }
}
