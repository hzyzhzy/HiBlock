package com.hzy.aidstudio.program;

/** Side-effect boundary implemented by the authoritative server host (or a recording host in tests). */
public interface ProgramHost {
    void message(ProgramContext ctx, String text);

    void title(ProgramContext ctx, String title, String subtitle);

    void sound(ProgramContext ctx, String soundId, float volume, float pitch);

    void particle(ProgramContext ctx, String particleId, int count, double dx, double dy, double dz);

    void openUi(ProgramContext ctx, String uiId);

    void refreshUi(ProgramContext ctx);

    void closeUi(ProgramContext ctx);

    boolean placeOwn(ProgramContext ctx, String designRef, int dx, int dy, int dz);

    boolean setOwnBlock(ProgramContext ctx, String designRef, int dx, int dy, int dz);

    boolean launchProjectile(ProgramContext ctx, String entityTypeId, double vx, double vy, double vz);

    default void onError(ProgramContext ctx, String message) {
    }
}
