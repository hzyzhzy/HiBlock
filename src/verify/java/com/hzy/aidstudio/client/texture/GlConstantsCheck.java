package com.hzy.aidstudio.client.texture;

import com.hzy.aidstudio.client.texture.TextureTestSupport.Checks;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * GL 常量核对（无需 OpenGL 上下文）：用反射读取 LWJGL 3.3.1 公开常量与 GlTextureArrayBackend 使用的符号字段，
 * 逐项比对期望的 OpenGL 枚举值，防止再出现手写错值（t12 指出的 0x89F4 应为 GL30.GL_TEXTURE_BINDING_2D_ARRAY=0x8C1D）。
 * 运行需要 lwjgl-opengl（及 lwjgl core）在 classpath；因此独立 main，不并入 TextureChannelCheck。
 */
public final class GlConstantsCheck {
    private static final Object[][] EXPECTED = {
            {"org.lwjgl.opengl.GL30", "GL_TEXTURE_2D_ARRAY", 0x8C1A},
            {"org.lwjgl.opengl.GL30", "GL_TEXTURE_BINDING_2D_ARRAY", 0x8C1D},
            {"org.lwjgl.opengl.GL11", "GL_RGBA8", 0x8058},
            {"org.lwjgl.opengl.GL11", "GL_RGBA", 0x1908},
            {"org.lwjgl.opengl.GL11", "GL_UNSIGNED_BYTE", 0x1401},
            {"org.lwjgl.opengl.GL11", "GL_TEXTURE_MIN_FILTER", 0x2801},
            {"org.lwjgl.opengl.GL11", "GL_TEXTURE_MAG_FILTER", 0x2800},
            {"org.lwjgl.opengl.GL11", "GL_TEXTURE_WRAP_S", 0x2802},
            {"org.lwjgl.opengl.GL11", "GL_TEXTURE_WRAP_T", 0x2803},
            {"org.lwjgl.opengl.GL11", "GL_NEAREST", 0x2600},
            {"org.lwjgl.opengl.GL11", "GL_LINEAR", 0x2601},
            {"org.lwjgl.opengl.GL12", "GL_CLAMP_TO_EDGE", 0x812F},
    };

    private GlConstantsCheck() {
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        Checks c = new Checks();

        Map<String, Integer> expectedByName = new LinkedHashMap<>();
        for (Object[] row : EXPECTED) {
            String className = (String) row[0];
            String name = (String) row[1];
            int expected = (Integer) row[2];
            expectedByName.put(name, expected);
            Field lwjglField = Class.forName(className).getField(name);
            lwjglField.setAccessible(true);
            int lwjglValue = lwjglField.getInt(null);
            c.eq(expected, lwjglValue, "LWJGL " + className.substring(className.lastIndexOf('.') + 1) + "." + name + " 枚举值（0x" + Integer.toHexString(expected) + "）");
        }
        Field noError = Class.forName("org.lwjgl.opengl.GL11").getField("GL_NO_ERROR");
        c.eq(0, noError.getInt(null), "LWJGL GL11.GL_NO_ERROR=0");

        // 反射读取后端实际使用的每个 GL_ 静态常量字段，要求与对应 LWJGL 符号及期望值三方一致。
        Set<String> seen = new HashSet<>();
        for (Field field : GlTextureArrayBackend.class.getDeclaredFields()) {
            if (!field.getName().startsWith("GL_")) continue;
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != int.class) continue;
            field.setAccessible(true);
            int backendValue = field.getInt(null);
            Integer expected = expectedByName.get(field.getName());
            c.ok(expected != null, "后端常量 " + field.getName() + " 已纳入核对表");
            if (expected != null) {
                c.eq(expected.intValue(), backendValue, "GlTextureArrayBackend." + field.getName() + " 与 GL 枚举值一致");
                Field lwjglField = Class.forName(classNameOf(field.getName())).getField(field.getName());
                c.eq(lwjglField.getInt(null), backendValue, "GlTextureArrayBackend." + field.getName() + " 直接等于 LWJGL 符号值");
                seen.add(field.getName());
            }
        }
        c.eq(expectedByName.size(), seen.size(), "核对表与后端 GL 常量字段一一覆盖（无遗漏/无多余）");

        // 本次回归的精确点：GL_TEXTURE_BINDING_2D_ARRAY 属于 GL30，值 35869=0x8C1D；旧错值 0x89F4=35316 不是有效枚举。
        c.eq(35869, GlTextureArrayBackend.GL_TEXTURE_BINDING_2D_ARRAY, "GL_TEXTURE_BINDING_2D_ARRAY=35869");
        c.eq(0x8C1D, GlTextureArrayBackend.GL_TEXTURE_BINDING_2D_ARRAY, "GL_TEXTURE_BINDING_2D_ARRAY=0x8C1D");
        c.eq(0x8C1D, GlConstantsCheck.class.getClassLoader().loadClass("org.lwjgl.opengl.GL30").getField("GL_TEXTURE_BINDING_2D_ARRAY").getInt(null), "GL30 符号反射值=0x8C1D");
        c.ok(GlTextureArrayBackend.GL_TEXTURE_BINDING_2D_ARRAY != 0x89F4, "旧错值 0x89F4 不再被使用");
        c.ok(!containsPublicIntConstant("org.lwjgl.opengl.GL11", 0x89F4)
                && !containsPublicIntConstant("org.lwjgl.opengl.GL12", 0x89F4)
                && !containsPublicIntConstant("org.lwjgl.opengl.GL13", 0x89F4)
                && !containsPublicIntConstant("org.lwjgl.opengl.GL14", 0x89F4)
                && !containsPublicIntConstant("org.lwjgl.opengl.GL15", 0x89F4)
                && !containsPublicIntConstant("org.lwjgl.opengl.GL20", 0x89F4)
                && !containsPublicIntConstant("org.lwjgl.opengl.GL30", 0x89F4), "0x89F4(35316) 不是 GL11..GL30 的任何有效枚举常量");
        // GL_CLAMP_TO_EDGE 定义在 GL12 而不是 GL11：用符号引用让编译器保证类归属。
        c.eq(org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE, GlTextureArrayBackend.GL_CLAMP_TO_EDGE, "GL_CLAMP_TO_EDGE 来源为 GL12");
        c.eq(org.lwjgl.opengl.GL30.GL_TEXTURE_BINDING_2D_ARRAY, GlTextureArrayBackend.GL_TEXTURE_BINDING_2D_ARRAY, "GL_TEXTURE_BINDING_2D_ARRAY 来源为 GL30");

        long ms = (System.nanoTime() - start) / 1_000_000L;
        System.out.println("[PASS] GL 常量符号来源与取值核对  断言=" + c.count + "  耗时=" + ms + " ms");
    }

    private static String classNameOf(String fieldName) {
        for (Object[] row : EXPECTED) {
            if (row[1].equals(fieldName)) return (String) row[0];
        }
        throw new IllegalArgumentException(fieldName);
    }

    /** 反射遍历指定 LWJGL 类的 public static int 常量，检查是否有给定值（null 值字段在 LWJGL 里存在，用 equals 读取）。 */
    private static boolean containsPublicIntConstant(String className, int value) throws Exception {
        Class<?> type = Class.forName(className);
        for (Field field : type.getFields()) {
            int modifiers = field.getModifiers();
            if (!Modifier.isStatic(modifiers) || field.getType() != int.class) continue;
            Object constant = field.get(null);
            if (constant instanceof Integer i && i == value) return true;
        }
        return false;
    }
}
