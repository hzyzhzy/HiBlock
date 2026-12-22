package com.hzy.aidstudio.client.ui;

import com.hzy.aidstudio.ProgramUiBus;
import net.minecraft.client.Minecraft;

/**
 * 客户端 {@link ProgramUiBus.Hooks} 接入：把服务端发来的 Open / Refresh / Close 转成
 * {@link StudioProgramScreen} 的生命周期。Net 已把回调切到客户端主线程，这里只做引用对账和 setScreen。
 */
public final class StudioUiRuntime implements ProgramUiBus.Hooks {
    private static final StudioUiRuntime INSTANCE = new StudioUiRuntime();

    private StudioProgramScreen current;
    private ProgramUiBus.Open currentOpen;

    private StudioUiRuntime() {}

    /** 在客户端 mod 初始化阶段调用一次；只挂 hooks，此时不触碰任何 GL/界面。 */
    public static void install() {
        ProgramUiBus.setHooks(INSTANCE);
    }

    @Override
    public void open(ProgramUiBus.Open ui) {
        Minecraft mc = Minecraft.getInstance();
        if (current != null && currentOpen != null && current.matches(ui.pos(), ui.uiId(), ui.programId())) {
            current.refresh(ui.programRevision(), ui.state());
            if (mc.screen != current) mc.setScreen(current);
            return;
        }
        current = new StudioProgramScreen(ui);
        currentOpen = ui;
        mc.setScreen(current);
    }

    @Override
    public void refresh(ProgramUiBus.Refresh ui) {
        if (current == null || currentOpen == null) return;
        if (!currentOpen.pos().equals(ui.pos()) || !currentOpen.uiId().equals(ui.uiId())
                || !currentOpen.programId().equals(ui.programId())) return;
        current.refresh(ui.programRevision(), ui.state());
    }

    @Override
    public void close(ProgramUiBus.Close ui) {
        if (current == null || currentOpen == null) return;
        if (!currentOpen.pos().equals(ui.pos()) || !currentOpen.uiId().equals(ui.uiId())) return;
        StudioProgramScreen screen = current;
        current = null;
        currentOpen = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen == screen) mc.setScreen(null);
    }

    /** 界面里的 ui:close 本地动作。 */
    static void closeFromUi(StudioProgramScreen screen) {
        if (INSTANCE.current == screen) {
            INSTANCE.current = null;
            INSTANCE.currentOpen = null;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen == screen) mc.setScreen(null);
    }

    static void screenClosed(StudioProgramScreen screen) {
        clearIfCurrent(screen);
    }

    static void screenRemoved(StudioProgramScreen screen) {
        clearIfCurrent(screen);
    }

    private static void clearIfCurrent(StudioProgramScreen screen) {
        if (INSTANCE.current == screen) {
            INSTANCE.current = null;
            INSTANCE.currentOpen = null;
        }
    }

    /** 登出：客户端缓存与界面都作废，等待下次登录重新同步。 */
    public static void onLogout() {
        INSTANCE.current = null;
        INSTANCE.currentOpen = null;
    }
}
