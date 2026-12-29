package me.bill.fakePlayerPlugin.command;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import me.bill.fakePlayerPlugin.FakePlayerPlugin;
import me.bill.fakePlayerPlugin.api.FppClickMode;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayer;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayerManager;
import me.bill.fakePlayerPlugin.fakeplayer.NmsPlayerSpawner;
import me.bill.fakePlayerPlugin.permission.Perm;
import me.bill.fakePlayerPlugin.util.BotAccess;
import me.bill.fakePlayerPlugin.util.FppScheduler;

/** Direct keyboard and mouse controls for a bot. */
public final class ControlCommand implements FppCommand {

    private final FakePlayerPlugin plugin;
    private final FakePlayerManager bots;
    private final Map<UUID, EnumSet<Key>> held = new ConcurrentHashMap<>();

    public ControlCommand(FakePlayerPlugin plugin, FakePlayerManager bots) {
        this.plugin = plugin;
        this.bots = bots;
        FppScheduler.runSyncRepeating(plugin, this::tick, 1L, 1L);
    }

    @Override
    public String getName() {
        return "control";
    }

    @Override
    public List<String> getAliases() {
        return List.of("key", "keys");
    }

    @Override
    public String getUsage() {
        return "<bot> <left|right|w|sneak|jump> <on|off|toggle|once>";
    }

    @Override
    public String getDescription() {
        return "Hold or release left-click, right-click, W, sneak and jump for a bot.";
    }

    @Override
    public String getPermission() {
        return Perm.CONTROL;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (args.length != 3) {
            sender.sendMessage("用法: /fpp control <假人> <left|right|w|sneak|jump> <on|off|toggle|once>");
            return true;
        }
        FakePlayer fp = bots.getByName(args[0]);
        if (fp == null || fp.getPlayer() == null || !fp.getPlayer().isOnline()) {
            sender.sendMessage("找不到在线假人: " + args[0]);
            return true;
        }
        if (sender instanceof Player player && !Perm.has(sender, Perm.ADMIN) && !BotAccess.canAdminister(player, fp)) {
            sender.sendMessage("你没有控制这个假人的权限。");
            return true;
        }

        Key key = Key.parse(args[1]);
        Mode mode = Mode.parse(args[2]);
        if (key == null || mode == null) {
            sender.sendMessage(getUsage());
            return true;
        }

        boolean active = held.computeIfAbsent(fp.getUuid(), ignored -> EnumSet.noneOf(Key.class)).contains(key);
        boolean enable = switch (mode) {
            case ON -> true;
            case OFF -> false;
            case TOGGLE -> !active;
            case ONCE -> true;
        };

        if (mode == Mode.ONCE) {
            pressOnce(fp, key);
            sender.sendMessage("已让 " + fp.getDisplayName() + " 执行一次 " + key.label + "。");
            return true;
        }

        if (enable) held.computeIfAbsent(fp.getUuid(), ignored -> EnumSet.noneOf(Key.class)).add(key);
        else {
            EnumSet<Key> state = held.get(fp.getUuid());
            if (state != null) {
                state.remove(key);
                if (state.isEmpty()) held.remove(fp.getUuid());
            }
            release(fp, key);
        }

        if ((key == Key.LEFT || key == Key.RIGHT) && enable) startClick(fp, key);
        sender.sendMessage((enable ? "已按住 " : "已释放 ") + key.label + "：" + fp.getDisplayName());
        return true;
    }

    private void pressOnce(FakePlayer fp, Key key) {
        if (key == Key.LEFT || key == Key.RIGHT) {
            startClick(fp, key, FppClickMode.ONCE);
            return;
        }
        Player bot = fp.getPlayer();
        if (bot == null) return;
        if (key == Key.W) NmsPlayerSpawner.setMovementForward(bot, 1.0f);
        if (key == Key.SNEAK) bot.setSneaking(true);
        if (key == Key.JUMP) NmsPlayerSpawner.setJumping(bot, true);
        FppScheduler.runAtEntityLaterWithId(plugin, bot, () -> {
            if (!bot.isOnline()) return;
            if (key == Key.W) NmsPlayerSpawner.setMovementForward(bot, 0.0f);
            if (key == Key.SNEAK) bot.setSneaking(false);
            if (key == Key.JUMP) NmsPlayerSpawner.setJumping(bot, false);
        }, 2L);
    }

    private void startClick(FakePlayer fp, Key key) {
        startClick(fp, key, FppClickMode.HOLD);
    }

    private void startClick(FakePlayer fp, Key key, FppClickMode mode) {
        if (key == Key.LEFT && plugin.getLeftClickCommand() != null) plugin.getLeftClickCommand().click(fp, mode);
        if (key == Key.RIGHT && plugin.getRightClickCommand() != null) plugin.getRightClickCommand().click(fp, mode);
    }

    private void release(FakePlayer fp, Key key) {
        if (key == Key.LEFT && plugin.getLeftClickCommand() != null) plugin.getLeftClickCommand().stopClicking(fp.getUuid());
        if (key == Key.RIGHT && plugin.getRightClickCommand() != null) plugin.getRightClickCommand().stopClicking(fp.getUuid());
        Player bot = fp.getPlayer();
        if (bot == null) return;
        if (key == Key.W) NmsPlayerSpawner.setMovementForward(bot, 0.0f);
        if (key == Key.SNEAK) bot.setSneaking(false);
        if (key == Key.JUMP) NmsPlayerSpawner.setJumping(bot, false);
    }

    private void tick() {
        for (Map.Entry<UUID, EnumSet<Key>> entry : held.entrySet()) {
            FakePlayer fp = bots.getByUuid(entry.getKey());
            if (fp == null) {
                held.remove(entry.getKey());
                continue;
            }
            if (fp.getPlayer() == null || !fp.getPlayer().isOnline()) continue;
            Player bot = fp.getPlayer();
            EnumSet<Key> keys = entry.getValue();
            FppScheduler.runAtEntity(plugin, bot, () -> {
                if (!bot.isOnline()) return;
                if (keys.contains(Key.W)) NmsPlayerSpawner.setMovementForward(bot, 1.0f);
                if (keys.contains(Key.SNEAK)) bot.setSneaking(true);
                if (keys.contains(Key.JUMP)) NmsPlayerSpawner.setJumping(bot, true);
            });
        }
    }

    public void stop() {
        for (Map.Entry<UUID, EnumSet<Key>> entry : held.entrySet()) {
            FakePlayer fp = bots.getByUuid(entry.getKey());
            if (fp != null) for (Key key : entry.getValue()) release(fp, key);
        }
        held.clear();
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return bots.getActiveNames().stream()
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .collect(Collectors.toCollection(ArrayList::new));
        }
        if (args.length == 2) return complete(List.of("left", "right", "w", "forward", "sneak", "crouch", "jump"), args[1]);
        if (args.length == 3) return complete(List.of("on", "off", "toggle", "once"), args[2]);
        return List.of();
    }

    private static List<String> complete(List<String> values, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.startsWith(lower)).toList();
    }

    private enum Key {
        LEFT("左键"), RIGHT("右键"), W("W"), SNEAK("蹲下"), JUMP("跳跃");

        private final String label;

        Key(String label) {
            this.label = label;
        }

        private static Key parse(String raw) {
            return switch (raw.toLowerCase(Locale.ROOT)) {
                case "left", "left-click" -> LEFT;
                case "right", "right-click" -> RIGHT;
                case "w", "forward" -> W;
                case "sneak", "crouch" -> SNEAK;
                case "jump" -> JUMP;
                default -> null;
            };
        }
    }

    private enum Mode {
        ON,
        OFF,
        TOGGLE,
        ONCE;

        private static Mode parse(String raw) {
            for (Mode mode : values()) if (mode.name().equalsIgnoreCase(raw)) return mode;
            return null;
        }
    }
}
