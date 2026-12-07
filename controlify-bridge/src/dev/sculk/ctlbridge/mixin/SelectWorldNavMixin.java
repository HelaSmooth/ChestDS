package dev.sculk.ctlbridge.mixin;

import java.util.Comparator;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenDirection;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Down from the world list used to land on the search box at the top, so the footer buttons
 * could not be reached with a controller. It now goes to Play Selected World, or else to the
 * first usable footer button.
 */
@Mixin(SelectWorldScreen.class)
public abstract class SelectWorldNavMixin extends Screen {
    @Shadow private WorldSelectionList list;
    @Shadow private Button playWorldButton;
    @Shadow protected EditBox searchBox;

    protected SelectWorldNavMixin(Component title) {
        super(title);
    }

    @Override
    public ComponentPath nextFocusPath(FocusNavigationEvent event) {
        ComponentPath path = super.nextFocusPath(event);
        if (!(event instanceof FocusNavigationEvent.ArrowNavigation arrow)
                || arrow.direction() != ScreenDirection.DOWN
                || this.list == null || this.getFocused() != this.list) {
            return path;
        }
        if (path != null && path.leafComponent() != this.searchBox) {
            return path;
        }
        Button target = this.playWorldButton != null && this.playWorldButton.active ? this.playWorldButton : null;
        if (target == null) {
            int listBottom = this.list.getBottom();
            target = this.children().stream()
                    .filter(c -> c instanceof Button b && b.active && b.getY() >= listBottom)
                    .map(c -> (Button) c)
                    .min(Comparator.comparingInt(Button::getY).thenComparingInt(Button::getX))
                    .orElse(null);
        }
        return target == null ? path : ComponentPath.path(this, ComponentPath.leaf(target));
    }
}
