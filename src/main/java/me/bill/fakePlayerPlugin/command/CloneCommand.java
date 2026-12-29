package me.bill.fakePlayerPlugin.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;

import me.bill.fakePlayerPlugin.FakePlayerPlugin;
import me.bill.fakePlayerPlugin.fakeplayer.BotGroupManager;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayer;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayerManager;
import me.bill.fakePlayerPlugin.fakeplayer.SkinProfile;
import me.bill.fakePlayerPlugin.permission.Perm;
import me.bill.fakePlayerPlugin.util.BotAccess;
import me.bill.fakePlayerPlugin.util.FppScheduler;

/** Clones a live bot's inventory, skin and visible settings into a new bot. */
public final class CloneCommand implements FppCommand {

    private final FakePlayerPlugin plugin;
    private final FakePlayerManager bots;
    private final BotGroupManager groups;

    public CloneCommand(FakePlayerPlugin plugin, FakePlayerManager bots, BotGroupManager groups) {
        this.plugin = plugin;
        this.bots = bots;
        this.groups = groups;
    }

    @Override
    public String getName() {
        return "clone";
    }

    @Override
    public List<String> getAliases() {
        return List.of("copy", "paste");
    }

    @Override
    public String getUsage() {
        return "<源假人> <新名字>";
    }

    @Override
    public String getDescription() {
        return "复制假人的位置、背包、装备、皮肤、显示名、蹲下状态和分组。";
    }

    @Override
    public String getPermission() {
        return Perm.CLONE;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (args.length != 2) {
            sender.sendMessage("用法: /fpp clone <源假人> <新名字>");
            return true;
        }
        FakePlayer source = bots.getByName(args[0]);
        if (source == null || source.getPlayer() == null || !source.getPlayer().isOnline()) {
            sender.sendMessage("找不到在线源假人: " + args[0]);
            return true;
        }
        if (sender instanceof Player player && !Perm.has(sender, Perm.ADMIN) && !BotAccess.canAdminister(player, source)) {
            sender.sendMessage("你没有复制这个假人的权限。");
            return true;
        }
        String newName = args[1];
        Location location = source.getLiveLocation();
        if (location == null || location.getWorld() == null) {
            sender.sendMessage("源假人没有有效位置。");
            return true;
        }

        int result = bots.spawn(location, 1, sender instanceof Player p ? p : null, newName, true);
        if (result <= 0) {
            sender.sendMessage("无法创建新假人，名字可能已存在或不符合 Minecraft 名称规则。");
            return true;
        }
        FppScheduler.runSyncLater(plugin, () -> {
            FakePlayer copy = bots.getByName(newName);
            if (copy == null || copy.getPlayer() == null) {
                sender.sendMessage("新假人创建失败: " + newName);
                return;
            }
            copyState(source, copy);
            groups.copyMembership(source.getName(), copy.getName());
            sender.sendMessage("已复制 " + source.getDisplayName() + " 为 " + copy.getDisplayName() + "。");
        }, 4L);
        sender.sendMessage("正在创建假人副本 " + newName + "...");
        return true;
    }

    private void copyState(FakePlayer source, FakePlayer copy) {
        Player sourcePlayer = source.getPlayer();
        Player copyPlayer = copy.getPlayer();
        if (sourcePlayer == null || copyPlayer == null) return;
        PlayerInventory from = sourcePlayer.getInventory();
        PlayerInventory to = copyPlayer.getInventory();
        to.setContents(cloneItems(from.getContents()));
        to.setArmorContents(cloneItems(from.getArmorContents()));
        to.setExtraContents(cloneItems(from.getExtraContents()));
        to.setHeldItemSlot(from.getHeldItemSlot());
        copyPlayer.setSneaking(sourcePlayer.isSneaking());
        copyPlayer.setSprinting(sourcePlayer.isSprinting());
        copyPlayer.setGameMode(sourcePlayer.getGameMode());
        copyPlayer.setTotalExperience(sourcePlayer.getTotalExperience());
        copyPlayer.setLevel(sourcePlayer.getLevel());
        copyPlayer.setExp(sourcePlayer.getExp());
        plugin.getFakePlayerManager().renameBot(copy, source.getDisplayName());
        SkinProfile skin = source.getResolvedSkin();
        if (skin != null && skin.isValid() && plugin.getSkinManager() != null) {
            plugin.getSkinManager().applySkinFromTextures(copy, skin.getValue(), skin.getSignature());
        }
    }

    private static org.bukkit.inventory.ItemStack[] cloneItems(org.bukkit.inventory.ItemStack[] items) {
        org.bukkit.inventory.ItemStack[] copy = new org.bukkit.inventory.ItemStack[items.length];
        for (int i = 0; i < items.length; i++) copy[i] = items[i] == null ? null : items[i].clone();
        return copy;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return bots.getActiveNames().stream()
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .collect(Collectors.toCollection(ArrayList::new));
        }
        return List.of();
    }
}
