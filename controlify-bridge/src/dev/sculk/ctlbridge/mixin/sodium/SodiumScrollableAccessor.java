package dev.sculk.ctlbridge.mixin.sodium;

import net.caffeinemc.mods.sodium.client.gui.options.control.AbstractScrollable;
import net.caffeinemc.mods.sodium.client.gui.widgets.ScrollbarWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractScrollable.class)
public interface SodiumScrollableAccessor {
    @Accessor("scrollbar")
    ScrollbarWidget ctlbridge$getScrollbar();
}
