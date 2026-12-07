package io.github.chestds.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.crafting.display.SmithingRecipeDisplay;
import net.minecraft.world.item.crafting.display.StonecutterRecipeDisplay;
import net.minecraft.world.inventory.RecipeBookMenu;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A recipe viewer's data, from the game's own recipe displays (the ones the recipe book uses), so
 * modded recipes that the recipe book can show are here too. Singleplayer: every recipe on the
 * built-in server. Multiplayer: the recipes the server has sent to the player's recipe book.
 */
final class Recipes {
    private Recipes() {}

    /** One way to make something. Slots are lists of item ids (any of them fits). */
    record Entry(int displayId, String kind, int width, List<List<String>> in, List<String> fuel,
                 String out, int count, String station, Set<String> uses) {}

    private static List<Entry> index;
    private static Object indexFor;

    private static int MAX_CHOICES = 24;

    static JsonObject items() {
        JsonArray arr = new JsonArray();
        for (Item item : BuiltInRegistries.ITEM) {
            ItemStack s = new ItemStack(item);
            if (s.isEmpty()) continue;
            JsonObject e = new JsonObject();
            e.addProperty("id", BuiltInRegistries.ITEM.getKey(item).toString());
            e.addProperty("name", s.getHoverName().getString());
            arr.add(e);
        }
        JsonObject o = new JsonObject();
        o.add("items", arr);
        return o;
    }

    static JsonObject find(String item, boolean uses) {
        JsonArray arr = new JsonArray();
        for (Entry e : index()) {
            if (uses ? !e.uses.contains(item) : !item.equals(e.out)) continue;
            JsonObject o = new JsonObject();
            o.addProperty("recipe", e.displayId);
            o.addProperty("kind", e.kind);
            o.addProperty("width", e.width);
            o.add("in", nested(e.in));
            o.add("fuel", list(e.fuel));
            o.addProperty("out", e.out);
            o.addProperty("count", e.count);
            o.addProperty("station", e.station);
            arr.add(o);
        }
        JsonObject o = new JsonObject();
        o.add("recipes", arr);
        Minecraft mc = Minecraft.getInstance();
        o.addProperty("canPlace", mc.player != null && (mc.player.containerMenu instanceof RecipeBookMenu || mc.gui.screen() == null));
        return o;
    }

    /** "Move ingredients": the same as clicking the recipe in the recipe book of the open crafting screen. */
    static JsonObject place(int displayId, boolean all) {
        Minecraft mc = Minecraft.getInstance();
        // the open crafting screen's menu; with no screen open, the inventory's own 2x2 grid (in
        // Creative the client shows another menu, but the server still has the inventory's)
        RecipeBookMenu menu = mc.player == null ? null
            : mc.player.containerMenu instanceof RecipeBookMenu m ? m
            : mc.gui.screen() == null ? mc.player.inventoryMenu : null;
        if (mc.player == null || displayId < 0 || menu == null) {
            JsonObject o = new JsonObject();
            o.addProperty("error", "open a crafting table or your inventory first");
            return o;
        }
        mc.gameMode.handlePlaceRecipe(menu.containerId, new RecipeDisplayId(displayId), all);
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    private static List<Entry> index() {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        Object key = server != null ? server : mc.player == null ? null : mc.player.getRecipeBook();
        if (index != null && indexFor == key) return index;
        List<Entry> out = new ArrayList<>();
        if (mc.level != null) {
            ContextMap ctx = SlotDisplayContext.fromLevel(mc.level);
            if (server != null) {
                var manager = server.getRecipeManager();
                for (RecipeHolder<?> h : manager.getRecipes()) {
                    manager.listDisplaysForRecipe(h.id(), entry -> add(out, entry.id().index(), entry.display(), ctx));
                }
            } else if (mc.player != null) {
                for (RecipeCollection c : mc.player.getRecipeBook().getCollections()) {
                    for (RecipeDisplayEntry entry : c.getRecipes()) add(out, entry.id().index(), entry.display(), ctx);
                }
            }
        }
        index = out;
        indexFor = key;
        return out;
    }

    private static void add(List<Entry> out, int id, RecipeDisplay d, ContextMap ctx) {
        try {
            List<List<String>> in = new ArrayList<>();
            List<String> fuel = List.of();
            String kind;
            int width = 3;
            if (d instanceof ShapedCraftingRecipeDisplay s) {
                kind = "shaped";
                // laid out in the top-left of a 3x3 grid, as the crafting table shows it
                for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) {
                    in.add(x < s.width() && y < s.height() ? ids(s.ingredients().get(x + y * s.width()), ctx) : List.of());
                }
            } else if (d instanceof ShapelessCraftingRecipeDisplay s) {
                kind = "shapeless";
                for (SlotDisplay sd : s.ingredients()) in.add(ids(sd, ctx));
            } else if (d instanceof FurnaceRecipeDisplay f) {
                kind = "smelting";
                width = 1;
                in.add(ids(f.ingredient(), ctx));
                fuel = ids(f.fuel(), ctx);
            } else if (d instanceof StonecutterRecipeDisplay s) {
                kind = "stonecutting";
                width = 1;
                in.add(ids(s.input(), ctx));
            } else if (d instanceof SmithingRecipeDisplay s) {
                kind = "smithing";
                width = 3;
                in.add(ids(s.template(), ctx));
                in.add(ids(s.base(), ctx));
                in.add(ids(s.addition(), ctx));
            } else {
                return;
            }
            ItemStack result = d.result().resolveForFirstStack(ctx);
            if (result.isEmpty()) return;
            String station = "";
            ItemStack st = d.craftingStation().resolveForFirstStack(ctx);
            if (!st.isEmpty()) station = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
            Set<String> uses = new LinkedHashSet<>();
            for (List<String> slot : in) uses.addAll(slot);
            out.add(new Entry(id, kind, width, in, fuel, BuiltInRegistries.ITEM.getKey(result.getItem()).toString(),
                result.getCount(), station, uses));
        } catch (Exception ignored) {
            // a modded display we can't read; leave it out
        }
    }

    private static List<String> ids(SlotDisplay sd, ContextMap ctx) {
        List<String> ids = new ArrayList<>();
        for (ItemStack s : sd.resolveForStacks(ctx)) {
            if (s.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            if (!ids.contains(id)) ids.add(id);
            if (ids.size() >= MAX_CHOICES) break;
        }
        return ids;
    }

    private static JsonArray list(List<String> l) {
        JsonArray a = new JsonArray();
        l.forEach(a::add);
        return a;
    }

    private static JsonArray nested(List<List<String>> l) {
        JsonArray a = new JsonArray();
        l.forEach(x -> a.add(list(x)));
        return a;
    }
}
