package net.tfminecraft.tfmccore.commands;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.tfmccore.TFMCCore;
import net.tfminecraft.tfmccore.Texts;
import net.tfminecraft.tfmccore.stones.StoneItems;
import net.tfminecraft.tfmccore.stones.StoneListener;

public class CoreCommands implements CommandExecutor {
    public String cmd1 = "tcore";

    private static final String RELOAD_PERMISSION = "tfmccore.reload";
    private static final String ADMIN_PERMISSION = "tfmccore.admin";
    private static final String RELOAD_TARGETS = "all|config|drops|stations|stats|whistle|lorestones|tfmc|guide";

    private final StatsCommand statsCommand = new StatsCommand();

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase(cmd1)) {
            return false;
        }

        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("pack")) {
            if (args.length > 2 || (args.length == 2 && !sender.hasPermission(ADMIN_PERMISSION))) {
                Texts.send(sender, "command.usage-pack");
                return true;
            }
            Player target = args.length == 2 ? Bukkit.getPlayerExact(args[1]) : sender instanceof Player player ? player : null;
            if (target == null) Texts.send(sender, "command.usage-pack-console");
            else TFMCCore.getInstance().sendResourcePack(target);
            return true;
        }

        if (args[0].equalsIgnoreCase("packretry")) {
            if (args.length != 2 || !sender.hasPermission(ADMIN_PERMISSION)) {
                Texts.send(sender, "command.usage-packretry");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) Texts.send(sender, "staff.not-online", "player", args[1]);
            else if (TFMCCore.getInstance().retryRequiredPack(target)) Texts.send(sender, "staff.pack-retrying", "player", target.getName());
            else Texts.send(sender, "staff.pack-not-failed", "player", target.getName());
            return true;
        }

        if (args[0].equalsIgnoreCase("stats")) {
            return statsCommand.handle(sender, Arrays.copyOfRange(args, 1, args.length));
        }

        if (args[0].equalsIgnoreCase("stones")) {
            return handleStones(sender, args);
        }

        if (args[0].equalsIgnoreCase("reload")) {
            return handleReload(sender, args);
        }

        sendUsage(sender);
        return true;
    }

    private boolean handleReload(CommandSender sender, String[] args) {
        if (!canReload(sender)) {
            Texts.send(sender, "command.no-permission");
            return true;
        }

        String target = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "all";
        boolean ok;
        String label;
        switch (target) {
            case "all" -> {
                ok = TFMCCore.getInstance().reloadAll();
                label = "all configs";
            }
            case "config" -> {
                ok = TFMCCore.getInstance().reloadConfigFile();
                label = "config";
            }
            case "drops" -> {
                ok = TFMCCore.getInstance().reloadDrops();
                label = "drops";
            }
            case "stations" -> {
                ok = TFMCCore.getInstance().reloadStations();
                label = "stations";
            }
            case "stats" -> {
                ok = TFMCCore.getInstance().reloadStatsConfigs();
                label = "stats";
            }
            case "whistle" -> {
                ok = TFMCCore.getInstance().reloadWhistleConfig();
                label = "animal whistle config";
            }
            case "lorestones" -> {
                ok = TFMCCore.getInstance().reloadStonesConfig();
                label = "lorestones config";
            }
            case "tfmc" -> {
                ok = TFMCCore.getInstance().reloadTfmcConfig();
                label = "/tfmc config";
            }
            case "guide" -> {
                ok = TFMCCore.getInstance().reloadGuideConfig();
                label = "/guide topics";
            }
            default -> {
                Texts.send(sender, "command.usage-reload", "targets", RELOAD_TARGETS);
                return true;
            }
        }

        // The whistle and stone texts used to be read with their own config, so every target rereads them
        Texts.reload(TFMCCore.getInstance());
        Texts.send(sender, ok ? "staff.reloaded" : "staff.reload-failed", "what", label);
        List<String> problems = Texts.problems();
        if (!problems.isEmpty()) {
            Texts.send(sender, "staff.problems", "count", problems.size());
            problems.forEach(problem -> Texts.send(sender, "staff.problem", "problem", problem));
        }
        return true;
    }

    private boolean handleStones(CommandSender sender, String[] args) {
        // The namestone colour palette clicks run this, so players need it without admin.
        if (args.length == 3 && (args[1].equalsIgnoreCase("colour") || args[1].equalsIgnoreCase("color"))) {
            StoneListener listener = TFMCCore.getStoneListener();
            if (sender instanceof Player player && listener != null) {
                listener.chooseColour(player, args[2]);
            }
            return true;
        }
        if (!sender.hasPermission(ADMIN_PERMISSION)) {
            Texts.send(sender, "command.no-permission");
            return true;
        }
        if (args.length < 2 || !args[1].equalsIgnoreCase("give")) {
            Texts.send(sender, "command.usage-stones");
            return true;
        }
        return handleStonesGive(sender, args);
    }

    // /tcore stones give <lorestone|namestone> [player] [amount]
    private boolean handleStonesGive(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Texts.send(sender, "command.usage-stones");
            return true;
        }

        StoneItems.Kind kind;
        if (args[2].equalsIgnoreCase("lorestone")) {
            kind = StoneItems.Kind.LORE;
        } else if (args[2].equalsIgnoreCase("namestone")) {
            kind = StoneItems.Kind.NAME;
        } else {
            Texts.send(sender, "staff.unknown-stone", "stone", args[2]);
            return true;
        }

        Player target;
        if (args.length >= 4) {
            target = Bukkit.getPlayerExact(args[3]);
            if (target == null) {
                Texts.send(sender, "staff.unknown-player", "player", args[3]);
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            Texts.send(sender, "command.usage-stones-console");
            return true;
        }

        int amount = 1;
        if (args.length >= 5) {
            try {
                amount = Integer.parseInt(args[4]);
            } catch (NumberFormatException ex) {
                Texts.send(sender, "staff.invalid-amount", "amount", args[4]);
                return true;
            }
            amount = Math.max(1, Math.min(64, amount));
        }

        StoneItems items = TFMCCore.getStoneItems();
        if (items == null) {
            Texts.send(sender, "staff.stones-not-ready");
            return true;
        }

        ItemStack stone = items.template(kind);
        if (stone == null) {
            Texts.send(sender, "staff.stone-unresolved");
            return true;
        }
        stone.setAmount(amount);
        items.giveOrDrop(target, stone);

        Texts.send(sender, "staff.stone-given",
                "amount", amount, "stone", args[2].toLowerCase(), "player", target.getName());
        return true;
    }

    private static boolean canReload(CommandSender sender) {
        return sender.hasPermission(RELOAD_PERMISSION) || sender.hasPermission(ADMIN_PERMISSION);
    }

    private static void sendUsage(CommandSender sender) {
        Texts.send(sender, "command.help-stats");
        if (canReload(sender)) {
            Texts.send(sender, "command.help-reload", "targets", RELOAD_TARGETS);
        }
        if (sender.hasPermission(ADMIN_PERMISSION)) {
            Texts.send(sender, "command.help-stones");
            Texts.send(sender, "command.help-packretry");
        }
    }
}
