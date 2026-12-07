package dev.sculk.ctlbridge.mixin;

import dev.isxander.sdl.SdlEvent;
import dev.isxander.sdl.SdlEvents;
import dev.sculk.ctlbridge.Ranges;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDL_Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Controlify takes only controller events, so it no longer swallows Minecraft's mouse and keyboard. */
@Mixin(targets = "dev.isxander.controlify.impl.controllermanager.SDLControllerBackend")
public class ControlifyBackendMixin {
    private static final SDL_Event CTLBRIDGE_BUF = SDL_Event.calloc();
    private static final MethodHandle CTLBRIDGE_READ;

    static {
        try {
            Class<?> codec = Class.forName("dev.isxander.sdl.ffm.SdlEventCodec", true, SdlEvent.class.getClassLoader());
            var read = codec.getDeclaredMethod("read", MemorySegment.class, SdlEvent.class);
            read.setAccessible(true);
            CTLBRIDGE_READ = MethodHandles.lookup().unreflect(read)
                    .asType(MethodType.methodType(void.class, MemorySegment.class, SdlEvent.class));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Controlify Android Bridge: SdlEventCodec.read not found", e);
        }
    }

    @Redirect(method = "pollEvents", at = @At(value = "INVOKE",
            target = "Ldev/isxander/sdl/SdlEvents;SDL_PollEvent(Ldev/isxander/sdl/SdlEvent;)Z"))
    private boolean ctlbridge$pollControllerOnly(SdlEvents events, SdlEvent out) {
        long at = CTLBRIDGE_BUF.address();
        if (SDLEvents.nSDL_PeepEvents(at, 1, SDLEvents.SDL_GETEVENT, Ranges.CONTROLLER_FIRST, Ranges.CONTROLLER_LAST) <= 0) {
            return false;
        }
        try {
            CTLBRIDGE_READ.invokeExact(MemorySegment.ofAddress(at).reinterpret(SDL_Event.SIZEOF), out);
        } catch (Throwable t) {
            throw new RuntimeException("Controlify Android Bridge: could not read an SDL event", t);
        }
        return true;
    }
}
