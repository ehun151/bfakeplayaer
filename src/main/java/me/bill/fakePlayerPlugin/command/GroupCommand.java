package me.bill.fakePlayerPlugin.command;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import me.bill.fakePlayerPlugin.FakePlayerPlugin;
import me.bill.fakePlayerPlugin.fakeplayer.BotGroupManager;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayer;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayerManager;
import me.bill.fakePlayerPlugin.permission.Perm;

/** Group management and fan-out execution for bot commands. */
public final class GroupCommand implements FppCommand {

    private final FakePlayerPlugin plugin;
    private final FakePlayerManager bots;
    private final BotGroupManager groups;

    public GroupCommand(FakePlayerPlugin plugin, FakePlayerManager bots, BotGroupManager groups) {
        this.plugin = plugin;
        this.bots = bots;
        this.groups = groups;
    }

    @Override
    public String getName() {
        return "group";
    }

    @Override
    public String getUsage() {
        return "create|delete|add|remove|list|aim|run ...  或  <group> <command> ...";
    }

    @Override
    public String getDescription() {
        return "Create bot groups, run commands for every member and aim at the nearest other group.";
    }

    @Override
    public String getPermission() {
        return Perm.GROUP;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("用法: /fpp group create|delete|add|remove|list|aim|run ...");
            sender.sendMessage("批量命令: /fpp group run <组名> <命令> [参数]，也可写 /fpp group <组名> <命令> [参数]");
            return true;
        }
        String first = args[0].toLowerCase(Locale.ROOT);
        return switch (first) {
            case "create" -> create(sender, args);
            case "delete", "remove-group" -> delete(sender, args);
            case "add" -> add(sender, args);
            case "remove" -> remove(sender, args);
            case "list" -> list(sender, args);
            case "aim", "look" -> aim(sender, args);
            case "run", "exec", "execute" -> run(sender, args, 1);
            default -> run(sender, args, 0);
        };
    }

    private boolean create(CommandSender sender, String[] args) {
        if (args.length != 2) {
            sender.sendMessage("用法: /fpp group create <组名>");
            return true;
        }
        sender.sendMessage(groups.create(args[1]) ? "已创建组 " + args[1] : "组名无效或已存在: " + args[1]);
        return true;
    }

    private boolean delete(CommandSender sender, String[] args) {
        if (args.length != 2) {
            sender.sendMessage("用法: /fpp group delete <组名>");
            return true;
        }
        sender.sendMessage(groups.delete(args[1]) ? "已删除组 " + args[1] : "找不到组: " + args[1]);
        return true;
    }

    private boolean add(CommandSender sender, String[] args) {
        if (args.length != 3) {
            sender.sendMessage("用法: /fpp group add <组名> <假人|all>");
            return true;
        }
        if (!groups.exists(args[1])) {
            sender.sendMessage("找不到组: " + args[1]);
            return true;
        }
        if (args[2].equalsIgnoreCase("all")) {
            sender.sendMessage(groups.add(args[1], "all") ? "已将在线假人加入组 " + args[1] : "没有可加入的在线假人。");
            return true;
        }
        FakePlayer fp = bots.getByName(args[2]);
        if (fp == null) {
            sender.sendMessage("找不到假人: " + args[2]);
            return true;
        }
        sender.sendMessage(groups.add(args[1], fp.getName()) ? "已将 " + fp.getName() + " 加入组 " + args[1] : "加入组失败。");
        return true;
    }

    private boolean remove(CommandSender sender, String[] args) {
        if (args.length != 3) {
            sender.sendMessage("用法: /fpp group remove <组名> <假人>");
            return true;
        }
        sender.sendMessage(groups.remove(args[1], args[2]) ? "已从组中移除 " + args[2] : "成员不在这个组中。");
        return true;
    }

    private boolean list(CommandSender sender, String[] args) {
        if (args.length == 1) {
            List<String> names = groups.getGroupNames();
            sender.sendMessage(names.isEmpty() ? "还没有创建假人组。" : "假人组: " + String.join(", ", names));
            return true;
        }
        if (!groups.exists(args[1])) {
            sender.sendMessage("找不到组: " + args[1]);
            return true;
        }
        Set<String> members = groups.getMembers(args[1]);
        sender.sendMessage("组 " + args[1] + " 的成员: " + (members.isEmpty() ? "(空)" : String.join(", ", members)));
        sender.sendMessage("自动瞄准: " + (groups.isAimEnabled(args[1]) ? "开启" : "关闭"));
        return true;
    }

    private boolean aim(CommandSender sender, String[] args) {
        if (args.length < 2 || args.length > 3) {
            sender.sendMessage("用法: /fpp group aim <组名> [on|off|toggle]");
            return true;
        }
        if (!groups.exists(args[1])) {
            sender.sendMessage("找不到组: " + args[1]);
            return true;
        }
        boolean enabled = args.length == 2
                ? !groups.isAimEnabled(args[1])
                : switch (args[2].toLowerCase(Locale.ROOT)) {
                    case "on", "true", "yes" -> true;
                    case "off", "false", "no" -> false;
                    case "toggle" -> !groups.isAimEnabled(args[1]);
                    default -> {
                        sender.sendMessage("状态只能是 on、off 或 toggle。");
                        yield groups.isAimEnabled(args[1]);
                    }
                };
        groups.setAim(args[1], enabled);
        sender.sendMessage("组 " + args[1] + " 的跨组自动瞄准已" + (enabled ? "开启" : "关闭") + "。");
        return true;
    }

    private boolean run(CommandSender sender, String[] args, int offset) {
        if (args.length < offset + 2) {
            sender.sendMessage("用法: /fpp group run <组名> <命令> [参数]");
            return true;
        }
        String groupName = args[offset];
        if (!groups.exists(groupName)) {
            sender.sendMessage("找不到组: " + groupName);
            return true;
        }
        String commandName = args[offset + 1].toLowerCase(Locale.ROOT);
        if (Set.of("group", "spawn", "clone", "copy", "paste", "delete", "despawn").contains(commandName)) {
            sender.sendMessage("这个命令不能作为组内批量命令执行。");
            return true;
        }
        FppCommand command = plugin.getCommandManager().getCommand(commandName);
        if (command == null || !command.canUse(sender)) {
            sender.sendMessage("找不到命令或你没有权限: " + commandName);
            return true;
        }
        String[] tail = Arrays.copyOfRange(args, offset + 2, args.length);
        int count = 0;
        for (String member : groups.getMembers(groupName)) {
            FakePlayer fp = bots.getByName(member);
            if (fp == null || fp.getPlayer() == null || !fp.getPlayer().isOnline()) continue;
            if (sender instanceof Player player && !Perm.has(sender, Perm.ADMIN) && !me.bill.fakePlayerPlugin.util.BotAccess.canAdminister(player, fp)) {
                continue;
            }
            command.execute(sender, prepend(fp.getName(), tail));
            count++;
        }
        sender.sendMessage("已对组 " + groupName + " 执行 " + commandName + "，处理 " + count + " 个假人。");
        return true;
    }

    private static String[] prepend(String first, String[] rest) {
        String[] out = new String[rest.length + 1];
        out[0] = first;
        System.arraycopy(rest, 0, out, 1, rest.length);
        return out;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 1) return complete(List.of("create", "delete", "add", "remove", "list", "aim", "run"), args[0]);
        if (args.length == 2 && args[0].equalsIgnoreCase("run")) return groups.getGroupNames();
        if (args.length == 2 && args[0].equalsIgnoreCase("aim")) return groups.getGroupNames();
        if (args.length == 2 && (args[0].equalsIgnoreCase("add") || args[0].equalsIgnoreCase("remove"))) return groups.getGroupNames();
        if (args.length == 3 && args[0].equalsIgnoreCase("add")) return bots.getActiveNames();
        if (args.length == 3 && args[0].equalsIgnoreCase("aim")) return complete(List.of("on", "off", "toggle"), args[2]);
        if (args.length == 3 && args[0].equalsIgnoreCase("run")) return plugin.getCommandManager().getCommands().stream().map(FppCommand::getName).toList();
        if (args.length >= 2 && groups.exists(args[0])) return plugin.getCommandManager().getCommands().stream().map(FppCommand::getName).toList();
        return List.of();
    }

    private static List<String> complete(List<String> values, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.startsWith(lower)).collect(Collectors.toList());
    }
}
