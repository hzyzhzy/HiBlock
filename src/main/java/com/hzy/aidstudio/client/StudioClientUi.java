package com.hzy.aidstudio.client;

import com.hzy.aidstudio.DesignDef;
import com.hzy.aidstudio.DesignRuntime;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

/**
 * 预留的设计交互入口：后续的 Screen 实现注册 {@link Opener} 后，客户端收到设计 id 即可调用 {@link #open(String)}。
 * 默认没有注册实现时返回 false；本阶段不创建任何界面。
 */
@OnlyIn(Dist.CLIENT)
public final class StudioClientUi {
    public interface Opener {
        /** 在主线程调用；design 可能为 null（尚未同步）。返回 true 表示已打开界面。 */
        boolean open(String designId, DesignDef design);
    }

    private static volatile Opener opener;

    private StudioClientUi() {}

    public static void setOpener(Opener next) {
        opener = next;
    }

    public static boolean open(String designId) {
        if (designId == null || designId.isEmpty()) return false;
        Opener current = opener;
        if (current == null) return false;
        DesignDef design = DesignRuntime.find(designId);
        if (design == null) design = DesignRuntime.clientDesign(designId);
        return current.open(designId, design);
    }
}
