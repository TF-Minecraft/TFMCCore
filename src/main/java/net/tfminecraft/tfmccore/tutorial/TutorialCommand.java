package net.tfminecraft.tfmccore.tutorial;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.tfminecraft.tfmccore.Texts;

/**
 * /tutorial. Everybody gets the menu of stations, and may type what they look for. Helpers see the status and put stations back. Everything that changes the clean copy or restarts the server
 * needs {@link #SAVE}: helpers have every permission on Tutorial except that one.
 */
final class TutorialCommand {
    static final String DESCRIPTION = "Find a tutorial and go there";
    static final String EDIT = "tfmccore.tutorial.edit";
    static final String SAVE = "tfmccore.tutorial.save";
    static final String FIX = "tfmccore.tutorial.fix";
    static final String STATUS = "tfmccore.tutorial.status";

    private final TutorialServer tutorial;

    TutorialCommand(TutorialServer tutorial) {
        this.tutorial = tutorial;
    }

    LiteralCommandNode<CommandSourceStack> build() {
        List<Station> repaired = tutorial.stations().all();
        Course course = tutorial.menu().course();
        return Commands.literal("tutorial")
                .executes(context -> {
                    CommandSender sender = context.getSource().getSender();
                    if (sender instanceof Player player) tutorial.menu().open(player);
                    else tutorial.menu().list(sender);
                    if (List.of(EDIT, FIX, SAVE, STATUS).stream().anyMatch(sender::hasPermission)) Texts.send(sender, "tutorial.usage");
                    return Command.SINGLE_SUCCESS;
                })
                .then(forPlayers("go").then(station(course.all()).executes(withStation(course.all(),
                        (sender, one) -> tutorial.menu().go((Player) sender, one)))))
                .then(forPlayers("return").executes(does(sender -> tutorial.menu().giveBack((Player) sender))))
                .then(forPlayers("empty").executes(does(sender -> tutorial.menu().empty((Player) sender, false)))
                        .then(Commands.literal("confirm").executes(does(sender -> tutorial.menu().empty((Player) sender, true)))))
                .then(forPlayers("storage").executes(does(sender -> tutorial.menu().storage().open((Player) sender))))
                .then(forPlayers("chest").executes(does(sender -> tutorial.menu().storage().giveChest((Player) sender))))
                .then(literal("status", STATUS).executes(does(tutorial::status)))
                .then(literal("edit", EDIT).requires(source -> source.getSender() instanceof Player && may(source, EDIT))
                        .executes(does(sender -> tutorial.edit((Player) sender))))
                .then(literal("save", SAVE)
                        .then(Commands.literal("all").executes(does(sender -> tutorial.save(sender, false)))
                                .then(Commands.literal("confirm").executes(does(sender -> tutorial.save(sender, true)))))
                        .then(station(repaired).executes(ready(withStation(repaired, tutorial::saveStation)))))
                .then(literal("fix", FIX)
                        .then(Commands.literal("here").requires(source -> source.getSender() instanceof Player)
                                .executes(ready(does(sender -> tutorial.fixHere((Player) sender)))))
                        .then(Commands.literal("all").executes(ready(does(sender -> tutorial.stations().fix(sender, repaired)))))
                        .then(station(repaired).executes(ready(withStation(repaired, (sender, one) -> tutorial.stations().fix(sender, List.of(one)))))))
                .then(literal("reset", SAVE).executes(ready(does(tutorial::reset)))
                        .then(Commands.literal("cancel").executes(does(tutorial::cancelReset))))
                .then(literal("undo", SAVE).executes(does(tutorial::undo)))
                // The words above always win, whoever types them
                .then(Commands.argument("words", StringArgumentType.greedyString()).requires(source -> source.getSender() instanceof Player)
                        .suggests((context, builder) -> {
                            course.suggest(builder.getRemaining()).forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            tutorial.menu().search((Player) context.getSource().getSender(), StringArgumentType.getString(context, "words"));
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(String name, String permission) {
        return Commands.literal(name).requires(source -> may(source, permission));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> forPlayers(String name) {
        return Commands.literal(name).requires(source -> source.getSender() instanceof Player);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> station(List<Station> stations) {
        return Commands.argument("station", StringArgumentType.word()).suggests((context, builder) -> {
            stations.stream().map(Station::id).filter(id -> id.startsWith(builder.getRemainingLowerCase()))
                    .forEach(builder::suggest);
            return builder.buildFuture();
        });
    }

    private static Command<CommandSourceStack> withStation(List<Station> stations, BiConsumer<CommandSender, Station> action) {
        return context -> {
            CommandSender sender = context.getSource().getSender();
            String id = StringArgumentType.getString(context, "station");
            stations.stream().filter(station -> station.id().equalsIgnoreCase(id)).findFirst().ifPresentOrElse(
                    station -> action.accept(sender, station), () -> Texts.send(sender, "tutorial.unknown-station", "station", id));
            return Command.SINGLE_SUCCESS;
        };
    }

    private Command<CommandSourceStack> ready(Command<CommandSourceStack> action) {
        return context -> tutorial.ready(context.getSource().getSender()) ? action.run(context) : Command.SINGLE_SUCCESS;
    }

    private static boolean may(CommandSourceStack source, String permission) {
        return source.getSender().hasPermission(permission);
    }

    private static Command<CommandSourceStack> does(Consumer<CommandSender> action) {
        return context -> {
            action.accept(context.getSource().getSender());
            return Command.SINGLE_SUCCESS;
        };
    }
}
