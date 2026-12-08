package io.github.chestds.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.LevelResource;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What ChestDS can ask for. Anything touching the game runs on the game's own thread. */
final class Ops {
    private Ops() {}

    static JsonObject handle(JsonObject req) throws Exception {
        String op = req.get("op").getAsString();
        return switch (op) {
            case "state" -> onGame(() -> state(req.has("chatAfter") ? req.get("chatAfter").getAsLong() : 0));
            case "select" -> onGame(() -> select(req.get("slot").getAsInt()));
            case "say" -> onGame(() -> say(req.get("text").getAsString()));
            case "text" -> onGame(() -> setText(req.get("id").getAsInt(), req.get("value").getAsString()));
            case "drop" -> onGame(() -> drop(req.get("slot").getAsInt(), req.has("all") && req.get("all").getAsBoolean()));
            case "sort" -> onGame(Ops::sort);
            case "craft" -> onGame(Ops::craft);
            case "move" -> onGame(() -> move(req.get("from").getAsInt(), req.get("to").getAsInt()));
            case "spread" -> {
                int[] to = new int[req.getAsJsonArray("to").size()];
                for (int k = 0; k < to.length; k++) to[k] = req.getAsJsonArray("to").get(k).getAsInt();
                yield onGame(() -> spread(req.get("from").getAsInt(), to, req.get("count").getAsInt()));
            }
            case "map" -> onGame(() -> map(req.has("radius") ? req.get("radius").getAsInt() : 64,
                req.has("cx") ? req.get("cx").getAsInt() : Integer.MIN_VALUE, req.has("cz") ? req.get("cz").getAsInt() : Integer.MIN_VALUE));
            // read straight from the loaded chunks on this thread, as minimap mods do, so the
            // game's frames never wait for the map
            case "chunks" -> chunks(req.getAsJsonArray("list"));
            case "pos" -> pos();
            case "debug" -> debug();
            case "figure" -> figure(req.has("turn") ? req.get("turn").getAsFloat() : 0f);
            case "items" -> onGame(Recipes::items);
            case "recipes" -> onGame(() -> Recipes.find(req.get("item").getAsString(), req.has("uses") && req.get("uses").getAsBoolean()));
            case "place" -> Recipes.place(req.get("recipe").getAsInt(), req.has("all") && req.get("all").getAsBoolean());
            case "skin" -> onGame(() -> skin(req.get("name").getAsString()));
            case "texture" -> onGame(() -> texture(req.get("path").getAsString()));
            case "icons" -> icons(req.getAsJsonArray("items"), req.has("size") ? req.get("size").getAsInt() : 64,
                req.has("whole") && req.get("whole").getAsBoolean());
            case "screen" -> screen(req.has("scale") ? req.get("scale").getAsInt() : 4);
            default -> error("unknown op " + op);
        };
    }

    interface GameCall { JsonObject call() throws Exception; }

    private static JsonObject onGame(GameCall c) throws Exception {
        return Minecraft.getInstance().submit(() -> {
            try { return c.call(); } catch (Exception e) { return error(String.valueOf(e)); }
        }).get(5, TimeUnit.SECONDS);
    }

    private static JsonObject error(String text) {
        JsonObject o = new JsonObject();
        o.addProperty("error", text);
        return o;
    }

    private static JsonObject ok() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    // ---- typing into the game's text boxes from the bottom screen ----

    /**
     * The text box the open screen's focus is on (world name, anvil, search), or null. Chat has
     * the bottom screen's own Chat tab.
     */
    private static EditBox focusedTextBox() {
        Screen screen = Minecraft.getInstance().gui.screen();
        if (screen == null || screen instanceof ChatScreen) return null;
        GuiEventListener f = screen.getFocused();
        while (f instanceof ContainerEventHandler c && c.getFocused() != null) f = c.getFocused();
        return f instanceof EditBox b && b.isVisible() && b.isActive() && b.isFocused() ? b : null;
    }

    private static Field maxLengthField;

    private static int maxLength(EditBox box) {
        try {
            if (maxLengthField == null) {
                maxLengthField = EditBox.class.getDeclaredField("maxLength");
                maxLengthField.setAccessible(true);
            }
            return maxLengthField.getInt(box);
        } catch (ReflectiveOperationException e) {
            return 256;
        }
    }

    /** Sets the focused text box's text, if it is still box [id] (as the game typed it: its own checks apply). */
    private static JsonObject setText(int id, String value) {
        EditBox box = focusedTextBox();
        if (box == null || System.identityHashCode(box) != id) return error("That text box is closed");
        box.setValue(value);
        JsonObject o = ok();
        o.addProperty("value", box.getValue());
        return o;
    }

    // ---- state: position, inventory, chat ----

    private static JsonObject state(long chatAfter) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        JsonObject o = new JsonObject();
        o.addProperty("inGame", p != null && mc.level != null);
        EditBox box = focusedTextBox();
        if (box != null) {
            JsonObject e = new JsonObject();
            e.addProperty("id", System.identityHashCode(box));
            e.addProperty("value", box.getValue());
            e.addProperty("label", box.getMessage().getString());
            e.addProperty("max", maxLength(box));
            o.add("edit", e);
        }
        if (p == null || mc.level == null) return o;

        o.addProperty("player", p.getGameProfile().name());
        o.add("armor", armor(p));
        BlockPos pos = p.blockPosition();
        o.addProperty("x", pos.getX());
        o.addProperty("y", pos.getY());
        o.addProperty("z", pos.getZ());
        o.addProperty("yaw", p.getYRot());
        o.addProperty("dimension", mc.level.dimension().identifier().toString());
        var sp = mc.getSingleplayerServer();
        // the pack's folder and the world's save folder: worlds often share a name ("New World")
        if (sp != null) o.addProperty("world", "local:" + mc.gameDirectory.getName() + "/"
            + sp.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName());
        else if (mc.getCurrentServer() != null) o.addProperty("world", "server:" + mc.getCurrentServer().ip);
        // where the player last died (the game keeps it for the recovery compass)
        p.getLastDeathLocation().ifPresent(g -> {
            JsonObject d = new JsonObject();
            d.addProperty("dimension", g.dimension().identifier().toString());
            d.addProperty("x", g.pos().getX());
            d.addProperty("y", g.pos().getY());
            d.addProperty("z", g.pos().getZ());
            o.add("death", d);
        });
        mc.level.getBiome(pos).unwrapKey().ifPresent(k -> {
            Identifier id = k.identifier();
            o.addProperty("biome", id.toString());
            o.addProperty("biomeName", Component.translatable("biome." + id.getNamespace() + "." + id.getPath()).getString());
        });

        Inventory inv = p.getInventory();
        o.addProperty("selected", inv.getSelectedSlot());
        o.addProperty("screenOpen", mc.gui.screen() != null);
        JsonArray slots = new JsonArray();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            JsonObject e = new JsonObject();
            e.addProperty("i", i);
            e.addProperty("id", BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
            e.addProperty("n", s.getCount());
            e.addProperty("name", s.getHoverName().getString());
            if (s.isDamageableItem() && s.isDamaged()) {
                e.addProperty("durability", 1f - (float) s.getDamageValue() / s.getMaxDamage());
            }
            slots.add(e);
        }
        // the 2x2 crafting grid (41-44) and its result (45), from the player's own inventory menu
        for (int i = 41; i <= 45; i++) {
            ItemStack s = p.inventoryMenu.getSlot(menuSlot(i)).getItem();
            if (s.isEmpty()) continue;
            JsonObject e = new JsonObject();
            e.addProperty("i", i);
            e.addProperty("id", BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
            e.addProperty("n", s.getCount());
            e.addProperty("name", s.getHoverName().getString());
            slots.add(e);
        }
        o.add("slots", slots);
        o.add("chat", chat(chatAfter));
        return o;
    }

    // ---- chat ----

    private static final Map<GuiMessage, Long> chatIds = new WeakHashMap<>();
    private static long nextChatId = 1;
    private static Field allMessages;
    private static final Pattern SENDER = Pattern.compile("^<([^>]{1,40})> ");

    @SuppressWarnings("unchecked")
    private static JsonArray chat(long after) {
        JsonArray out = new JsonArray();
        try {
            if (allMessages == null) {
                allMessages = net.minecraft.client.gui.components.ChatComponent.class.getDeclaredField("allMessages");
                allMessages.setAccessible(true);
            }
            List<GuiMessage> all = (List<GuiMessage>) allMessages.get(Minecraft.getInstance().gui.hud.getChat());
            // newest first in the game's list; number them oldest first
            for (int i = all.size() - 1; i >= 0; i--) {
                GuiMessage m = all.get(i);
                Long id = chatIds.get(m);
                if (id == null) { id = nextChatId++; chatIds.put(m, id); }
                if (id <= after) continue;
                JsonObject e = new JsonObject();
                e.addProperty("seq", id);
                String text = m.content().getString();
                e.addProperty("text", text);
                boolean player = m.source() == GuiMessageSource.PLAYER;
                e.addProperty("player", player);
                Matcher sm = SENDER.matcher(text);
                if (player && sm.find()) e.addProperty("sender", sm.group(1));
                e.add("parts", parts(m.content()));
                out.add(e);
            }
        } catch (Exception e) {
            // chat stays empty rather than breaking the rest of the state
        }
        return out;
    }

    /** The message as coloured runs, so ChestDS can draw it like the game does. */
    private static JsonArray parts(Component c) {
        JsonArray arr = new JsonArray();
        c.visit((Style style, String text) -> {
            if (text.isEmpty()) return Optional.empty();
            JsonObject e = new JsonObject();
            e.addProperty("t", text);
            TextColor color = style.getColor();
            e.addProperty("c", color == null ? 0xFFFFFF : color.getValue());
            arr.add(e);
            return Optional.empty();
        }, Style.EMPTY);
        return arr;
    }

    private static JsonObject say(String text) {
        var conn = Minecraft.getInstance().getConnection();
        if (conn == null || text.isBlank()) return error("not connected");
        if (text.startsWith("/")) conn.sendCommand(text.substring(1));
        else conn.sendChat(text);
        return ok();
    }

    /** A player's skin: the picture itself for the game's built-in skins, or the downloaded file's name in assets/skins. */
    private static JsonObject skin(String name) throws Exception {
        var conn = Minecraft.getInstance().getConnection();
        var info = conn == null ? null : conn.getPlayerInfo(name);
        if (info == null) return error("no player " + name);
        var body = info.getSkin().body();
        boolean slim = info.getSkin().model() == net.minecraft.world.entity.player.PlayerModelType.SLIM;
        if (body instanceof net.minecraft.core.ClientAsset.DownloadedTexture dl) {
            JsonObject o = new JsonObject();
            String url = dl.url();
            o.addProperty("hash", url.substring(url.lastIndexOf('/') + 1));
            o.addProperty("url", url);
            o.addProperty("slim", slim);
            // the face to show if the skin can't be had: the player's default (Steve, Alex, ...)
            o.addProperty("fallback", net.minecraft.client.resources.DefaultPlayerSkin.get(info.getProfile().id()).body().texturePath().toString());
            return o;
        }
        JsonObject t = texture(body.texturePath().toString());
        t.addProperty("slim", slim);
        // one of the game's default skins: maybe the player's own hasn't been fetched yet
        t.addProperty("provisional", body.texturePath().getPath().startsWith("textures/entity/player/"));
        return t;
    }

    // ---- inventory actions ----

    private static JsonObject select(int slot) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || slot < 0 || slot > 8) return error("no hotbar slot " + slot);
        p.getInventory().setSelectedSlot(slot);
        return ok();
    }

    /** Inventory index (0-8 hotbar, 9-35 main, 36-39 armour feet..head, 40 off-hand) to the inventory screen's slot number. */
    private static int menuSlot(int i) {
        if (i < 9) return 36 + i;
        if (i < 36) return i;
        if (i < 40) return 8 - (i - 36);
        if (i == 40) return 45;
        if (i <= 44) return i - 40; // crafting grid
        return 0;                   // crafting result
    }

    static final int RESULT = 45;

    /** The stack at an index: 0-40 the inventory, 41-44 the crafting grid, 45 its result. */
    private static ItemStack at(LocalPlayer p, int i) {
        return i <= 40 ? p.getInventory().getItem(i) : p.inventoryMenu.getSlot(menuSlot(i)).getItem();
    }

    /**
     * Survival: the inventory clicks need the inventory itself to be the open menu, with nothing on
     * the cursor. Creative sets slots directly (as the Creative screen does), so it's always free.
     */
    private static boolean inventoryFree(LocalPlayer p) {
        if (p.hasInfiniteMaterials()) return true;
        return p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty();
    }

    private static void click(LocalPlayer p, int menuSlot, int button, ContainerInput input) {
        Minecraft.getInstance().gameMode.handleContainerInput(p.inventoryMenu.containerId, menuSlot, button, input, p);
    }

    private static JsonObject drop(int slot, boolean all) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || !inventoryFree(p)) return error("close the open screen first");
        if (p.hasInfiniteMaterials()) {
            // Creative: a survival-inventory throw would also count as a creative drop on the
            // server and drop the item twice; do what the Creative inventory screen does instead
            if (slot == RESULT) return ok();
            ItemStack stack = at(p, slot);
            if (stack.isEmpty()) return ok();
            int n = all ? stack.getCount() : 1;
            ItemStack dropped = stack.copyWithCount(n);
            ItemStack left = stack.copyWithCount(stack.getCount() - n);
            creativeSet(p, slot, left);
            mc.gameMode.handleCreativeModeItemDrop(dropped);
            return ok();
        }
        click(p, menuSlot(slot), all ? 1 : 0, ContainerInput.THROW);
        return ok();
    }

    /** Creative: set a slot the way the Creative inventory screen does (a survival click would be counted twice). */
    private static void creativeSet(LocalPlayer p, int slot, ItemStack stack) {
        if (slot <= 40) p.getInventory().setItem(slot, stack);
        else p.inventoryMenu.getSlot(menuSlot(slot)).set(stack);
        Minecraft.getInstance().gameMode.handleCreativeModeItemAdd(stack, menuSlot(slot));
    }

    /** Creative: craft once from the 2x2 grid into [to], using up one of each ingredient as crafting does. */
    private static JsonObject creativeCraft(LocalPlayer p, int to) {
        ItemStack result = at(p, RESULT).copy();
        if (result.isEmpty()) return ok();
        ItemStack b = at(p, to).copy();
        if (!b.isEmpty() && !(ItemStack.isSameItemSameComponents(result, b) && b.getCount() + result.getCount() <= b.getMaxStackSize())) {
            return error("no room there");
        }
        if (b.isEmpty()) b = result; else b.grow(result.getCount());
        for (int i = 41; i <= 44; i++) {
            ItemStack g = at(p, i).copy();
            if (g.isEmpty()) continue;
            ItemStack left = g.getItem().getCraftingRemainder() == null ? ItemStack.EMPTY : g.getItem().getCraftingRemainder().create();
            g.shrink(1);
            creativeSet(p, i, g.isEmpty() ? left : g);
        }
        creativeSet(p, to, b);
        return ok();
    }

    /** Tapping the crafting result: as shift-clicking it, crafted into the inventory (Creative: once). */
    private static JsonObject craft() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !inventoryFree(p)) return error("close the open screen first");
        if (at(p, RESULT).isEmpty()) return ok();
        if (p.hasInfiniteMaterials()) {
            ItemStack r = at(p, RESULT);
            int to = -1;
            for (int i : new int[]{0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35}) {
                ItemStack s = at(p, i);
                if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, r) && s.getCount() + r.getCount() <= s.getMaxStackSize()) { to = i; break; }
            }
            if (to < 0) for (int i = 0; i < 36; i++) if (at(p, i).isEmpty()) { to = i; break; }
            if (to < 0) return error("inventory full");
            return creativeCraft(p, to);
        }
        click(p, 0, 0, ContainerInput.QUICK_MOVE);
        return ok();
    }

    /** Moves the stack in [from] to [to]: into an empty slot, onto the same item, or swapping with another. */
    private static JsonObject move(int from, int to) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !inventoryFree(p)) return error("close the open screen first");
        if (from == to || from < 0 || to < 0 || from > RESULT || to >= RESULT) return ok();
        if (from == RESULT) {
            // taking the result crafts it: only onto an empty slot or the same item with room
            ItemStack r = at(p, RESULT), b = at(p, to);
            if (r.isEmpty()) return ok();
            if (!b.isEmpty() && !(ItemStack.isSameItemSameComponents(r, b) && b.getCount() + r.getCount() <= b.getMaxStackSize())) {
                return error("no room there");
            }
            if (p.hasInfiniteMaterials()) return creativeCraft(p, to);
            click(p, 0, 0, ContainerInput.PICKUP);
            click(p, menuSlot(to), 0, ContainerInput.PICKUP);
            return ok();
        }
        if (p.hasInfiniteMaterials()) {
            ItemStack a = at(p, from).copy(), b = at(p, to).copy();
            if (a.isEmpty()) return ok();
            if (!b.isEmpty() && ItemStack.isSameItemSameComponents(a, b)) {
                int room = Math.max(0, b.getMaxStackSize() - b.getCount());
                int n = Math.min(room, a.getCount());
                b.grow(n); a.shrink(n);
                creativeSet(p, to, b);
                creativeSet(p, from, a.isEmpty() ? ItemStack.EMPTY : a);
            } else {
                creativeSet(p, to, a);
                creativeSet(p, from, b);
            }
            return ok();
        }
        click(p, menuSlot(from), 0, ContainerInput.PICKUP);
        click(p, menuSlot(to), 0, ContainerInput.PICKUP);
        if (!p.inventoryMenu.getCarried().isEmpty()) click(p, menuSlot(from), 0, ContainerInput.PICKUP);
        return ok();
    }

    /**
     * Puts [count] items from [from] into the slots [to], shared out evenly (the rest stays), as
     * holding a stack in Pocket Edition and dragging it, or right-clicking one by one in Java.
     * Slots holding a different item are skipped.
     */
    private static JsonObject spread(int from, int[] to, int count) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !inventoryFree(p)) return error("close the open screen first");
        if (from < 0 || from >= RESULT || count <= 0) return ok();
        ItemStack a = at(p, from);
        if (a.isEmpty()) return ok();
        java.util.List<Integer> targets = new java.util.ArrayList<>();
        for (int t : to) {
            if (t < 0 || t >= RESULT || t == from || targets.contains(t)) continue;
            ItemStack b = at(p, t);
            if (b.isEmpty() || (ItemStack.isSameItemSameComponents(a, b) && b.getCount() < b.getMaxStackSize())) targets.add(t);
        }
        if (targets.isEmpty()) return ok();
        count = Math.min(count, a.getCount());
        int each = Math.max(1, count / targets.size());
        if (p.hasInfiniteMaterials()) {
            ItemStack left = a.copy();
            int given = 0;
            for (int t : targets) {
                if (given >= count || left.isEmpty()) break;
                ItemStack b = at(p, t).copy();
                int n = Math.min(each, count - given);
                n = Math.min(n, b.isEmpty() ? left.getMaxStackSize() : b.getMaxStackSize() - b.getCount());
                if (n <= 0) continue;
                b = b.isEmpty() ? left.copyWithCount(n) : b.copyWithCount(b.getCount() + n);
                left.shrink(n); given += n;
                creativeSet(p, t, b);
            }
            creativeSet(p, from, left.isEmpty() ? ItemStack.EMPTY : left);
            return ok();
        }
        // pick the stack up, place one at a time with right clicks, put the rest back
        click(p, menuSlot(from), 0, ContainerInput.PICKUP);
        int given = 0;
        for (int t : targets) {
            for (int k = 0; k < each && given < count && !p.inventoryMenu.getCarried().isEmpty(); k++) {
                int before = p.inventoryMenu.getCarried().getCount();
                click(p, menuSlot(t), 1, ContainerInput.PICKUP);
                if (p.inventoryMenu.getCarried().getCount() >= before) break; // that slot took nothing
                given++;
            }
        }
        if (!p.inventoryMenu.getCarried().isEmpty()) click(p, menuSlot(from), 0, ContainerInput.PICKUP);
        return ok();
    }

    /** Merges stacks of the same item, then orders the 27 storage slots by item, fullest first. */
    private static JsonObject sort() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !inventoryFree(p)) return error("close the open screen first");
        Inventory inv = p.getInventory();
        if (p.hasInfiniteMaterials()) return creativeSort(p, inv);
        // merge
        for (int a = 9; a < 36; a++) {
            for (int b = a + 1; b < 36; b++) {
                ItemStack sa = inv.getItem(a), sb = inv.getItem(b);
                if (sa.isEmpty() || sb.isEmpty() || sa.getCount() >= sa.getMaxStackSize()) continue;
                if (!ItemStack.isSameItemSameComponents(sa, sb)) continue;
                click(p, b, 0, ContainerInput.PICKUP);
                click(p, a, 0, ContainerInput.PICKUP);
                if (!p.inventoryMenu.getCarried().isEmpty()) click(p, b, 0, ContainerInput.PICKUP);
            }
        }
        // order
        List<ItemStack> wanted = new ArrayList<>();
        for (int i = 9; i < 36; i++) if (!inv.getItem(i).isEmpty()) wanted.add(inv.getItem(i).copy());
        wanted.sort(Comparator.<ItemStack, String>comparing(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString())
            .thenComparing(s -> -s.getCount()));
        for (int k = 0; k < wanted.size(); k++) {
            int target = 9 + k;
            ItemStack want = wanted.get(k);
            ItemStack there = inv.getItem(target);
            if (ItemStack.isSameItemSameComponents(there, want) && there.getCount() == want.getCount()) continue;
            int from = -1;
            for (int i = target + 1; i < 36; i++) {
                ItemStack s = inv.getItem(i);
                if (ItemStack.isSameItemSameComponents(s, want) && s.getCount() == want.getCount()) { from = i; break; }
            }
            if (from < 0) continue;
            click(p, from, 0, ContainerInput.PICKUP);
            click(p, target, 0, ContainerInput.PICKUP);
            if (!p.inventoryMenu.getCarried().isEmpty()) click(p, from, 0, ContainerInput.PICKUP);
        }
        return ok();
    }

    /** Creative: work out the sorted storage and set each slot directly. */
    private static JsonObject creativeSort(LocalPlayer p, Inventory inv) {
        List<ItemStack> merged = new ArrayList<>();
        for (int i = 9; i < 36; i++) {
            ItemStack s = inv.getItem(i).copy();
            if (s.isEmpty()) continue;
            for (ItemStack m : merged) {
                if (s.isEmpty()) break;
                if (!ItemStack.isSameItemSameComponents(m, s)) continue;
                int n = Math.min(m.getMaxStackSize() - m.getCount(), s.getCount());
                m.grow(n); s.shrink(n);
            }
            if (!s.isEmpty()) merged.add(s);
        }
        merged.sort(Comparator.<ItemStack, String>comparing(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString())
            .thenComparing(s -> -s.getCount()));
        for (int i = 9; i < 36; i++) {
            ItemStack want = i - 9 < merged.size() ? merged.get(i - 9) : ItemStack.EMPTY;
            ItemStack have = inv.getItem(i);
            if (ItemStack.isSameItemSameComponents(have, want) && have.getCount() == want.getCount()) continue;
            creativeSet(p, i, want);
        }
        return ok();
    }

    // ---- map ----

    /** The loaded terrain around the player, one pixel per block, in the game's map colours (ARGB; 0 = not loaded). */
    private static JsonObject map(int radius, int cx, int cz) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        LocalPlayer p = mc.player;
        if (level == null || p == null) return error("not in a world");
        radius = Math.max(16, Math.min(radius, 256));
        int size = radius * 2;
        if (cx == Integer.MIN_VALUE) { cx = p.getBlockX(); cz = p.getBlockZ(); }
        int x0 = cx - radius, z0 = cz - radius;
        int[] heights = new int[size + 1];
        ByteBuffer buf = ByteBuffer.allocate(size * size * 4).order(ByteOrder.BIG_ENDIAN);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // the row north of the map, for shading the first row
        for (int x = 0; x < size; x++) heights[x] = surface(level, x0 + x, z0 - 1);
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int wx = x0 + x, wz = z0 + z;
                if (!level.hasChunk(wx >> 4, wz >> 4)) { buf.putInt(0); heights[x] = Integer.MIN_VALUE; continue; }
                int h = surface(level, wx, wz);
                pos.set(wx, h - 1, wz);
                BlockState state = level.getBlockState(pos);
                int color;
                if (!state.getFluidState().isEmpty()) {
                    int depth = 0;
                    BlockPos.MutableBlockPos d = pos.mutable();
                    while (depth < 12 && !level.getBlockState(d).getFluidState().isEmpty()) { d.move(0, -1, 0); depth++; }
                    MapColor mcol = state.getMapColor(level, pos);
                    MapColor.Brightness b = depth > 8 ? MapColor.Brightness.LOW : depth > 3 ? MapColor.Brightness.NORMAL : MapColor.Brightness.HIGH;
                    color = mcol.calculateARGBColor(b);
                } else {
                    MapColor mcol = state.getMapColor(level, pos);
                    int north = heights[x];
                    MapColor.Brightness b = north == Integer.MIN_VALUE || h == north ? MapColor.Brightness.NORMAL
                        : h > north ? MapColor.Brightness.HIGH : MapColor.Brightness.LOW;
                    color = mcol == MapColor.NONE ? 0 : mcol.calculateARGBColor(b);
                }
                heights[x] = h;
                buf.putInt(color);
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("x0", x0);
        o.addProperty("z0", z0);
        o.addProperty("size", size);
        o.addProperty("argb", Base64.getEncoder().encodeToString(buf.array()));
        return o;
    }

    private static int abgrToArgb(int abgr) {
        int a = abgr >>> 24, b = (abgr >> 16) & 0xFF, g = (abgr >> 8) & 0xFF, r = abgr & 0xFF;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** The game picture, shrunk by scale (for the companion's blurred background). */
    private static JsonObject screen(int scale) throws Exception {
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            try {
                var target = mc.gameRenderer.mainRenderTarget();
                int s = Math.max(1, scale);
                while (s > 1 && (target.width % s != 0 || target.height % s != 0)) s--;
                net.minecraft.client.Screenshot.takeScreenshot(target, s, img -> {
                    try (img) {
                        done.complete(image(img.getWidth(), img.getHeight(), img.getPixels()));
                    } catch (Throwable t) {
                        done.complete(error(String.valueOf(t)));
                    }
                });
            } catch (Throwable t) {
                done.complete(error(String.valueOf(t)));
            }
        });
        return done.get(10, TimeUnit.SECONDS);
    }

    private static net.minecraft.client.resources.model.EquipmentAssetManager equipmentAssets;

    /**
     * What the player wears, as the game draws it on them: per slot (head, chest, legs, feet), the
     * equipment texture layers, each with its dye colour (ARGB) or -1. Modded armour included.
     */
    private static JsonObject armor(LocalPlayer p) {
        JsonObject out = new JsonObject();
        try {
            if (equipmentAssets == null) {
                var f = net.minecraft.client.renderer.entity.EntityRenderDispatcher.class.getDeclaredField("equipmentAssets");
                f.setAccessible(true);
                equipmentAssets = (net.minecraft.client.resources.model.EquipmentAssetManager) f.get(Minecraft.getInstance().getEntityRenderDispatcher());
            }
        } catch (ReflectiveOperationException e) {
            return out;
        }
        String[] names = {"feet", "legs", "chest", "head"};
        for (int k = 0; k < 4; k++) {
            ItemStack stack = p.getInventory().getItem(36 + k);
            var eq = stack.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
            if (eq == null || eq.assetId().isEmpty()) continue;
            var type = k == 1 ? net.minecraft.client.resources.model.EquipmentClientInfo.LayerType.HUMANOID_LEGGINGS
                              : net.minecraft.client.resources.model.EquipmentClientInfo.LayerType.HUMANOID;
            var dyed = stack.get(net.minecraft.core.component.DataComponents.DYED_COLOR);
            JsonArray layers = new JsonArray();
            for (var layer : equipmentAssets.get(eq.assetId().get()).getLayers(type)) {
                if (layer.usePlayerTexture()) continue;
                int color = -1;
                if (layer.dyeable().isPresent()) {
                    if (dyed != null) color = 0xFF000000 | dyed.rgb();
                    else if (layer.dyeable().get().colorWhenUndyed().isPresent()) color = 0xFF000000 | layer.dyeable().get().colorWhenUndyed().get();
                    else continue; // only drawn when dyed
                }
                JsonObject l = new JsonObject();
                l.addProperty("tex", layer.getTextureLocation(type).toString());
                l.addProperty("color", color);
                layers.add(l);
            }
            out.add(names[k], layers);
        }
        return out;
    }

    /** What decides whether the controller is listened to: for tracking down lost presses. */
    private static JsonObject debug() {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("active", mc.isWindowActive());
        o.addProperty("grabbed", mc.mouseHandler.isMouseGrabbed());
        var screen = mc.gui.screen();
        o.addProperty("screen", screen == null ? "" : screen.getClass().getSimpleName());
        try {
            Object c = Class.forName("dev.isxander.controlify.impl.Controlify").getMethod("instance").invoke(null);
            o.addProperty("mode", String.valueOf(c.getClass().getMethod("currentInputMode").invoke(c)));
        } catch (ReflectiveOperationException | LinkageError e) {
            o.addProperty("mode", "?");
        }
        return o;
    }

    private static JsonObject pos() {
        LocalPlayer p = Minecraft.getInstance().player;
        JsonObject o = new JsonObject();
        if (p == null) return o;
        o.addProperty("x", p.getX());
        o.addProperty("y", p.getY());
        o.addProperty("z", p.getZ());
        o.addProperty("yaw", p.getYRot());
        return o;
    }

    /** Map colours (ARGB, 0 = nothing) of whole chunks, [cx, cz] each; chunks the game hasn't loaded are left out. */
    private static JsonObject chunks(JsonArray list) {
        Level level = Minecraft.getInstance().level;
        if (level == null) return error("not in a world");
        JsonArray out = new JsonArray();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] north = new int[16];
        for (int n = 0; n < Math.min(list.size(), 256); n++) {
            JsonArray c = list.get(n).getAsJsonArray();
            int cx = c.get(0).getAsInt(), cz = c.get(1).getAsInt();
            try {
            if (!level.hasChunk(cx, cz)) continue;
            int x0 = cx << 4, z0 = cz << 4;
            boolean northLoaded = level.hasChunk(cx, cz - 1);
            for (int x = 0; x < 16; x++) north[x] = northLoaded ? surface(level, x0 + x, z0 - 1) : Integer.MIN_VALUE;
            ByteBuffer buf = ByteBuffer.allocate(16 * 16 * 4).order(ByteOrder.BIG_ENDIAN);
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int h = surface(level, x0 + x, z0 + z);
                    buf.putInt(columnColor(level, pos, x0 + x, z0 + z, h, north[x]));
                    north[x] = h;
                }
            }
            JsonObject e = new JsonObject();
            e.addProperty("x", cx);
            e.addProperty("z", cz);
            e.addProperty("argb", Base64.getEncoder().encodeToString(buf.array()));
            out.add(e);
            } catch (RuntimeException changing) {
                // the chunk changed under us; it's asked for again later
            }
        }
        JsonObject o = new JsonObject();
        o.add("chunks", out);
        return o;
    }

    /** One column's map colour, shaded against the column north of it as the game's maps do. */
    private static int columnColor(Level level, BlockPos.MutableBlockPos pos, int wx, int wz, int h, int north) {
        pos.set(wx, h - 1, wz);
        BlockState state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) {
            int depth = 0;
            BlockPos.MutableBlockPos d = pos.mutable();
            while (depth < 12 && !level.getBlockState(d).getFluidState().isEmpty()) { d.move(0, -1, 0); depth++; }
            MapColor.Brightness b = depth > 8 ? MapColor.Brightness.LOW : depth > 3 ? MapColor.Brightness.NORMAL : MapColor.Brightness.HIGH;
            return state.getMapColor(level, pos).calculateARGBColor(b);
        }
        MapColor mcol = state.getMapColor(level, pos);
        if (mcol == MapColor.NONE) return 0;
        MapColor.Brightness b = north == Integer.MIN_VALUE || h == north ? MapColor.Brightness.NORMAL
            : h > north ? MapColor.Brightness.HIGH : MapColor.Brightness.LOW;
        return mcol.calculateARGBColor(b);
    }

    private static int surface(Level level, int x, int z) {
        return level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    // ---- pictures from the game ----

    /** A picture from the game's resources (e.g. minecraft:textures/font/ascii.png), as ARGB pixels. */
    private static JsonObject texture(String path) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        var res = mc.getResourceManager().getResource(Identifier.parse(path));
        if (res.isEmpty()) return error("no " + path);
        try (InputStream in = res.get().open(); NativeImage img = NativeImage.read(in)) {
            return image(img.getWidth(), img.getHeight(), img.getPixels());
        }
    }

    private static JsonObject image(int w, int h, int[] argb) {
        ByteBuffer buf = ByteBuffer.allocate(argb.length * 4).order(ByteOrder.BIG_ENDIAN);
        for (int v : argb) buf.putInt(v);
        JsonObject o = new JsonObject();
        o.addProperty("w", w);
        o.addProperty("h", h);
        o.addProperty("argb", Base64.getEncoder().encodeToString(buf.array()));
        return o;
    }

    /**
     * Item pictures drawn by the game's own GUI item renderer (3D blocks and modded items look
     * exactly as in the inventory), read back from the GPU.
     */
    private static JsonObject icons(JsonArray items, int size, boolean whole) throws Exception {
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        Minecraft.getInstance().execute(() -> {
            try {
                renderIcons(items, Math.max(16, Math.min(size, 128)), whole, done);
            } catch (Throwable t) {
                done.complete(error(String.valueOf(t)));
            }
        });
        return done.get(15, TimeUnit.SECONDS);
    }

    // ---- the player's figure, as the inventory screen draws it ----

    /** The inventory's figure box, in GUI units, and how much sharper than the GUI to render it. */
    private static final int FIG_W = 49, FIG_H = 70, FIG_SCALE = 30, FIG_RES = 5;
    private static net.minecraft.client.gui.render.pip.GuiEntityRenderer figureRenderer;

    /** The newest figure picture, and whether a new one is being rendered. */
    private static volatile JsonObject latestFigure;
    private static final java.util.concurrent.atomic.AtomicBoolean figureBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile float figureTurn;
    private static int figureCount;

    /**
     * The player rendered by the game, 3D, facing us; [turn] (-1..1) turns them as the mouse does
     * in the inventory. Answers with the newest picture at once and starts the next one, so asking
     * often gives a smooth figure without anyone waiting for a render.
     */
    private static JsonObject figure(float turn) throws Exception {
        figureTurn = Math.max(-1f, Math.min(1f, turn));
        CompletableFuture<JsonObject> first = latestFigure == null ? new CompletableFuture<>() : null;
        if (figureBusy.compareAndSet(false, true)) {
            Minecraft.getInstance().execute(() -> {
                CompletableFuture<JsonObject> done = new CompletableFuture<>();
                done.whenComplete((o, t) -> {
                    if (o != null && !o.has("error")) { o.addProperty("n", ++figureCount); latestFigure = o; }
                    figureBusy.set(false);
                    if (first != null) first.complete(o != null ? o : error(String.valueOf(t)));
                });
                try {
                    renderFigure(figureTurn, done);
                } catch (Throwable t) {
                    done.complete(error(String.valueOf(t)));
                }
            });
        }
        if (first != null && !first.isDone() && latestFigure == null) {
            // someone else's render may be the one under way: wait for whichever lands first
            for (int i = 0; i < 300 && latestFigure == null && !first.isDone(); i++) Thread.sleep(10);
        }
        if (latestFigure != null) return latestFigure;
        return first != null && first.isDone() ? first.get() : error("no figure yet");
    }

    private static void renderFigure(float turn, CompletableFuture<JsonObject> done) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null) { done.complete(error("not in game")); return; }
        // as InventoryScreen.extractEntityInInventoryFollowsMouse, with the mouse [turn] off centre
        var extract = net.minecraft.client.gui.screens.inventory.InventoryScreen.class
            .getDeclaredMethod("extractRenderState", net.minecraft.world.entity.LivingEntity.class);
        extract.setAccessible(true);
        var rs = (net.minecraft.client.renderer.entity.state.EntityRenderState) extract.invoke(null, p);
        float f = (float) Math.atan(turn);
        var rotation = new org.joml.Quaternionf().rotateZ((float) Math.PI);
        var camera = new org.joml.Quaternionf().rotateX(0f);
        rotation.mul(camera);
        if (rs instanceof net.minecraft.client.renderer.entity.state.LivingEntityRenderState l) {
            l.bodyRot = 180f + f * 20f;
            l.yRot = f * 20f;
            l.xRot = l.pose == net.minecraft.world.entity.Pose.FALL_FLYING ? 0f : 0f;
            l.boundingBoxWidth /= l.scale;
            l.boundingBoxHeight /= l.scale;
            l.scale = 1f;
        }
        // full light (block and sky 15), as in the game's inventory, not the light where they stand
        rs.lightCoords = 0xF000F0;
        var translation = new org.joml.Vector3f(0f, rs.boundingBoxHeight / 2f + 0.0625f, 0f);
        var state = new net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState(
            rs, translation, rotation, camera, 0, 0, FIG_W, FIG_H, FIG_SCALE, null);
        if (figureRenderer == null) figureRenderer = new net.minecraft.client.gui.render.pip.GuiEntityRenderer(mc.getEntityRenderDispatcher());
        figureRenderer.prepare(state, new net.minecraft.client.renderer.state.gui.GuiRenderState(), mc.gameRenderer.featureRenderDispatcher(), FIG_RES);
        var field = net.minecraft.client.gui.render.pip.PictureInPictureRenderer.class.getDeclaredField("texture");
        field.setAccessible(true);
        GpuTexture tex = (GpuTexture) field.get(figureRenderer);
        if (tex == null) { done.complete(error("no figure texture")); return; }
        readFigure(tex, done);
    }

    private static void readFigure(GpuTexture tex, CompletableFuture<JsonObject> done) {
        int w = tex.getWidth(0), h = tex.getHeight(0), bs = tex.getFormat().blockSize();
        GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "ChestDS figure", 9, (long) w * h * bs);
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(tex, buffer, 0L, () -> {
            try (GpuBufferSlice.MappedView view = buffer.map(true, false)) {
                ByteBuffer data = view.data();
                int[] argb = new int[w * h];
                // the texture's first row is the picture's bottom
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) argb[x + y * w] = abgrToArgb(data.getInt((x + (h - 1 - y) * w) * bs));
                done.complete(image(w, h, argb));
            } catch (Throwable t) {
                done.complete(error(String.valueOf(t)));
            } finally {
                buffer.close();
            }
        }, 0);
    }

    private static void renderIcons(JsonArray items, int slot, boolean whole, CompletableFuture<JsonObject> done) {
        Minecraft mc = Minecraft.getInstance();
        List<String> ids = new ArrayList<>();
        for (var e : items) ids.add(e.getAsString());
        int texSize = GuiItemAtlas.computeTextureSizeFor(slot, ids.size());
        GuiItemAtlas atlas = new GuiItemAtlas(mc.gameRenderer.featureRenderDispatcher(), texSize, slot);
        List<GuiItemAtlas.SlotView> views = new ArrayList<>();
        GpuTexture texture = null;
        for (String id : ids) {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
            ItemStack stack = new ItemStack(item);
            if (stack.isEmpty() || item == Blocks.AIR.asItem()) { views.add(null); continue; }
            TrackingItemStackRenderState st = new TrackingItemStackRenderState();
            mc.getItemModelResolver().updateForTopItem(st, stack, ItemDisplayContext.GUI, mc.level, mc.player, 0);
            GuiItemAtlas.SlotView v = st.isEmpty() ? null : atlas.getOrUpdate(st);
            views.add(v);
            if (v != null && texture == null) texture = v.textureView().texture();
        }
        if (texture == null) { atlas.close(); done.complete(new JsonObject()); return; }
        final GpuTexture tex = texture;
        Thread later = new Thread(() -> {
            try { Thread.sleep(40); } catch (InterruptedException ignored) {}
            mc.execute(() -> {
                try { readIcons(tex, atlas, ids, views, slot, whole, done); }
                catch (Throwable t) { atlas.close(); done.complete(error(String.valueOf(t))); }
            });
        }, "ChestDS icons");
        later.setDaemon(true);
        later.start();
    }

    private static void readIcons(GpuTexture tex, GuiItemAtlas atlas, List<String> ids, List<GuiItemAtlas.SlotView> views,
                                  int slot, boolean whole, CompletableFuture<JsonObject> done) {
        int w = tex.getWidth(0), h = tex.getHeight(0), bs = tex.getFormat().blockSize();
        GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "ChestDS icons", 9, (long) w * h * bs);
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(tex, buffer, 0L, () -> {
            try (GpuBufferSlice.MappedView view = buffer.map(true, false)) {
                ByteBuffer data = view.data();
                JsonObject out = new JsonObject();
                out.addProperty("size", slot);
                if (whole) {
                    int[] all = new int[w * h];
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) all[x + y * w] = abgrToArgb(data.getInt((x + (h - 1 - y) * w) * bs));
                    out.add("atlas", image(w, h, all));
                }
                JsonObject icons = new JsonObject();
                for (int k = 0; k < ids.size(); k++) {
                    GuiItemAtlas.SlotView v = views.get(k);
                    if (v == null) continue;
                    int px0 = Math.round(v.u0() * w), px1 = Math.round(v.u1() * w);
                    int vy0 = Math.round(Math.min(v.v0(), v.v1()) * h), vy1 = Math.round(Math.max(v.v0(), v.v1()) * h);
                    int iw = px1 - px0, ih = vy1 - vy0;
                    int[] argb = new int[iw * ih];
                    for (int y = 0; y < ih; y++) {
                        for (int x = 0; x < iw; x++) {
                            // v counts up from the texture's first row, which is the picture's bottom
                            int row = vy1 - 1 - y;
                            argb[x + y * iw] = abgrToArgb(data.getInt(((px0 + x) + row * w) * bs));
                        }
                    }
                    icons.add(ids.get(k), image(iw, ih, argb));
                }
                out.add("icons", icons);
                done.complete(out);
            } catch (Throwable t) {
                done.complete(error(String.valueOf(t)));
            } finally {
                buffer.close();
                atlas.close();
            }
        }, 0);
    }
}
