package dev.sculk.ctlbridge.mixin;

import com.mojang.blaze3d.platform.SDLEventHandler;
import dev.sculk.ctlbridge.Ranges;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDL_Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Minecraft takes every event but the controller ones, which stay queued for Controlify. */
@Mixin(SDLEventHandler.class)
public class VanillaEventsMixin {
    @Redirect(method = "pollEvents", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/sdl/SDLEvents;SDL_PollEvent(Lorg/lwjgl/sdl/SDL_Event;)Z"))
    private boolean ctlbridge$pollNonController(SDL_Event event) {
        SDLEvents.SDL_PumpEvents();
        long at = event.address();
        if (SDLEvents.nSDL_PeepEvents(at, 1, SDLEvents.SDL_GETEVENT, SDLEvents.SDL_EVENT_FIRST, Ranges.CONTROLLER_FIRST - 1) > 0) {
            return true;
        }
        return SDLEvents.nSDL_PeepEvents(at, 1, SDLEvents.SDL_GETEVENT, Ranges.CONTROLLER_LAST + 1, SDLEvents.SDL_EVENT_LAST) > 0;
    }

    @Redirect(method = "flushInputEvents", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/sdl/SDLEvents;SDL_FlushEvents(II)V"))
    private void ctlbridge$flushNonController(int min, int max) {
        if (min < Ranges.CONTROLLER_FIRST) SDLEvents.SDL_FlushEvents(min, Math.min(max, Ranges.CONTROLLER_FIRST - 1));
        if (max > Ranges.CONTROLLER_LAST) SDLEvents.SDL_FlushEvents(Math.max(min, Ranges.CONTROLLER_LAST + 1), max);
    }
}
