package io.github.chestds.companion;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Before the game makes its graphics device: no persistent mapped buffers (GL_ARB_buffer_storage).
 * On Android the GL calls go through MobileGlues, which has to emulate persistent, coherent
 * mappings on OpenGL ES; chunk geometry uploaded that way (Sodium uploads through the game's
 * buffers) sometimes reached the GPU half-written, as huge stretched texture sheets in the world.
 * Without it the game uses plain buffer uploads. The game has the switch but no setting for it.
 *
 * Off by default: measured on the AYN Thor (Optimize Shader, render distance 8, VSync, cap 120)
 * plain uploads cost a third of the frame rate (58.5 -> 34 fps, render thread maxed). Turn it on
 * with -Dchestds.noBufferStorage=true to test the texture-sheet glitch.
 */
public final class GraphicsFixes implements PreLaunchEntrypoint {
    private static final Logger LOG = LoggerFactory.getLogger("ChestDS");

    @Override
    public void onPreLaunch() {
        if (!Boolean.getBoolean("chestds.noBufferStorage")) return;
        try {
            var field = Class.forName("com.mojang.renderpearl.backend.opengl.GlDevice").getDeclaredField("USE_GL_ARB_buffer_storage");
            field.setAccessible(true);
            field.setBoolean(null, false);
            LOG.info("ChestDS: persistent mapped buffers off (GL_ARB_buffer_storage)");
        } catch (Throwable t) {
            LOG.warn("ChestDS: could not turn off GL_ARB_buffer_storage", t);
        }
    }
}
