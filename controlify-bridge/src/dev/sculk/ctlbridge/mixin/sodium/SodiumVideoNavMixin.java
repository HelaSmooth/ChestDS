package dev.sculk.ctlbridge.mixin.sodium;

import java.util.List;
import net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen;
import net.caffeinemc.mods.sodium.client.gui.options.control.ControlElement;
import net.caffeinemc.mods.sodium.client.gui.widgets.KeyBoundButtonWidget;
import net.caffeinemc.mods.sodium.client.gui.widgets.OptionListWidget;
import net.caffeinemc.mods.sodium.client.gui.widgets.ScrollbarWidget;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenDirection;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Sodium's video settings list could not be walked with a controller: down jumped straight to
 * Done and the list never scrolled. Up/down now step through every enabled option (all pages
 * are one long list) and scroll it into view; left/right change the focused option the same
 * way the keyboard arrows do; down past the last option goes to Apply (or Done).
 */
@Mixin(VideoSettingsScreen.class)
public abstract class SodiumVideoNavMixin extends Screen {
    @Shadow private OptionListWidget optionList;
    @Shadow private KeyBoundButtonWidget applyButton;
    @Shadow private KeyBoundButtonWidget closeButton;

    @Unique private ControlElement ctlbridge$last;

    protected SodiumVideoNavMixin(Component title) {
        super(title);
    }

    @Override
    public ComponentPath nextFocusPath(FocusNavigationEvent event) {
        if (!(event instanceof FocusNavigationEvent.ArrowNavigation arrow) || this.optionList == null) {
            return super.nextFocusPath(event);
        }
        List<ControlElement> controls = this.optionList.getControls().stream()
                .filter(c -> c.getOption().isEnabled())
                .toList();
        if (controls.isEmpty()) {
            return super.nextFocusPath(event);
        }
        ScreenDirection dir = arrow.direction();
        GuiEventListener focused = this.getFocused();
        ControlElement current = null;
        if (focused == this.optionList && this.optionList.getFocused() instanceof ControlElement ce) {
            current = ce;
        }

        if (current != null) {
            if (dir == ScreenDirection.LEFT || dir == ScreenDirection.RIGHT) {
                // SDL scancodes: 80 = left arrow, 79 = right arrow (what KeyEvent.isLeft/isRight check).
                current.keyPressed(new KeyEvent(dir == ScreenDirection.LEFT ? 80 : 79, 0, 0));
                return null;
            }
            int i = controls.indexOf(current);
            int j = i + (dir == ScreenDirection.DOWN ? 1 : -1);
            if (i >= 0 && j >= 0 && j < controls.size()) {
                return this.ctlbridge$focus(controls.get(j));
            }
            if (i >= 0 && j >= controls.size()) {
                KeyBoundButtonWidget target = this.applyButton != null && this.applyButton.nextFocusPath(event) != null
                        ? this.applyButton : this.closeButton;
                if (target != null) {
                    return ComponentPath.path(this, ComponentPath.leaf(target));
                }
            }
            return super.nextFocusPath(event);
        }

        boolean onFooter = focused != null && (focused == this.applyButton || focused == this.closeButton);
        if ((onFooter && dir == ScreenDirection.UP) || (focused == null && dir == ScreenDirection.DOWN)
                || (focused == this.optionList)) {
            ControlElement target = this.ctlbridge$last != null && controls.contains(this.ctlbridge$last)
                    ? this.ctlbridge$last : this.ctlbridge$firstVisible(controls);
            return this.ctlbridge$focus(target);
        }
        return super.nextFocusPath(event);
    }

    @Unique
    private ControlElement ctlbridge$firstVisible(List<ControlElement> controls) {
        int top = this.optionList.getY();
        for (ControlElement c : controls) {
            if (c.getY() >= top) {
                return c;
            }
        }
        return controls.get(0);
    }

    @Unique
    private ComponentPath ctlbridge$focus(ControlElement c) {
        this.ctlbridge$last = c;
        ScrollbarWidget bar = ((SodiumScrollableAccessor) this.optionList).ctlbridge$getScrollbar();
        if (bar != null) {
            int top = this.optionList.getY();
            int bottom = this.optionList.getLimitY();
            int y = c.getY();
            int h = c.getHeight();
            int amount = bar.getScrollAmount();
            if (y < top) {
                bar.scrollTo(amount - (top - y) - h); // one row extra so a group header shows
            } else if (y + h > bottom) {
                bar.scrollTo(amount + (y + h - bottom) + h / 2);
            }
        }
        return ComponentPath.path(this, ComponentPath.path(this.optionList, ComponentPath.leaf(c)));
    }
}
