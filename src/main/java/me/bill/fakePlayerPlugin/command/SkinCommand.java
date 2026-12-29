package me.bill.fakePlayerPlugin.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;

import me.bill.fakePlayerPlugin.FakePlayerPlugin;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayer;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayerManager;
import me.bill.fakePlayerPlugin.fakeplayer.SkinProfile;
import me.bill.fakePlayerPlugin.lang.Lang;
import me.bill.fakePlayerPlugin.permission.Perm;
import me.bill.fakePlayerPlugin.util.BotAccess;
import me.bill.fakePlayerPlugin.util.FppScheduler;

public final class SkinCommand implements FppCommand {

    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final FakePlayerPlugin plugin;
    private final FakePlayerManager bots;

    public SkinCommand(FakePlayerPlugin plugin, FakePlayerManager bots) {
        this.plugin = plugin;
        this.bots = bots;
    }

    @Override
    public String getName() {
        return "skin";
    }

    @Override
    public String getUsage() {
        return "<假人名> <玩家名>";
    }

    @Override
    public String getDescription() {
        return "直接按 Minecraft 玩家名获取皮肤并应用到假人。";
    }

    @Override
    public String getPermission() {
        return Perm.SKIN;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (args.length != 2) {
            sender.sendMessage(Lang.get("skin-usage"));
            return true;
        }

        FakePlayer bot = bots.getByName(args[0]);
        if (bot == null || bot.getPlayer() == null || !bot.getPlayer().isOnline()) {
            sender.sendMessage(Lang.get("skin-bot-not-found", "bot", args[0]));
            return true;
        }

        if (sender instanceof Player player && !Perm.has(sender, Perm.ADMIN) && !BotAccess.canAdminister(player, bot)) {
            sender.sendMessage(Lang.get("no-permission"));
            return true;
        }

        String playerName = args[1].trim();
        if (!PLAYER_NAME.matcher(playerName).matches()) {
            sender.sendMessage(Lang.get("skin-player-invalid"));
            return true;
        }

        Player botBody = bot.getPlayer();
        sender.sendMessage(Lang.get("skin-fetching", "bot", bot.getName(), "player", playerName));

        try {
            PlayerProfile profile = Bukkit.createProfile(playerName);
            profile.update().whenComplete((updated, error) -> {
                if (!plugin.isEnabled()) return;
                if (error != null || updated == null) {
                    sendAsync(sender, Lang.get("skin-fetch-failed", "player", playerName));
                    return;
                }

                ProfileProperty textures = updated.getProperties().stream()
                        .filter(property -> "textures".equalsIgnoreCase(property.getName()))
                        .findFirst()
                        .orElse(null);
                if (textures == null || textures.getValue() == null || textures.getValue().isBlank()) {
                    sendAsync(sender, Lang.get("skin-player-not-found", "player", playerName));
                    return;
                }

                String resolvedName = updated.getName() == null || updated.getName().isBlank()
                        ? playerName
                        : updated.getName();
                SkinProfile skin = new SkinProfile(textures.getValue(), textures.getSignature(), "player:" + resolvedName);
                FppScheduler.runAtEntity(plugin, botBody, () -> applySkin(sender, bot, botBody, skin, resolvedName));
            });
        } catch (RuntimeException exception) {
            sendAsync(sender, Lang.get("skin-fetch-failed", "player", playerName));
        }
        return true;
    }

    private void applySkin(CommandSender sender, FakePlayer bot, Player botBody, SkinProfile skin, String playerName) {
        if (!plugin.isEnabled()) return;
        if (bots.getByName(bot.getName()) != bot || !botBody.isOnline()) {
            sendAsync(sender, Lang.get("skin-bot-not-found", "bot", bot.getName()));
            return;
        }

        if (!plugin.getSkinManager().applySkinFromProfile(bot, skin)) {
            sendAsync(sender, Lang.get("skin-apply-failed", "bot", bot.getName()));
            return;
        }

        bot.setSkinName(playerName);
        sendAsync(sender, Lang.get("skin-applied", "bot", bot.getName(), "player", playerName));
    }

    private void sendAsync(CommandSender sender, net.kyori.adventure.text.Component message) {
        if (sender instanceof Player player) {
            FppScheduler.runAtEntity(plugin, player, () -> {
                if (player.isOnline()) player.sendMessage(message);
            });
            return;
        }
        FppScheduler.runSync(plugin, () -> sender.sendMessage(message));
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (!canUse(sender)) return List.of();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return bots.getActiveNames().stream()
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .collect(Collectors.toCollection(ArrayList::new));
        }
        if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .limit(50)
                    .collect(Collectors.toCollection(ArrayList::new));
        }
        return List.of();
    }
}
