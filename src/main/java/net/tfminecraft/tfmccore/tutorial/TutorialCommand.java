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
 * /tutorial. Helpers see the status and put stations back. Everything that changes the clean copy or restarts the server
 * needs {@link #SAVE}: helpers have every permission on Tutorial except that one.
 */
final class TutorialCommand {
    static final String DESCRIPTION = "Tutorial map: status, repairs, edit mode and saves";
    static final String EDIT = "tfmccore.tutorial.edit";
    static final String SAVE = "tfmccore.tutorial.save";
    static final String FIX = "tfmccore.tutorial.fix";
    static final String STATUS = "tfmccore.tutorial.status";

    private final TutorialServer tutorial;

    TutorialCommand(TutorialServer tutorial) {
        this.tutorial = tutorial;
    }

    LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("tutorial")
                .requires(source -> may(source, EDIT) || may(source, FIX) || may(source, SAVE) || may(source, STATUS))
                .executes(does(sender -> Texts.send(sender, "tutorial.usage")))
                .then(literal("status", STATUS).executes(does(tutorial::status)))
                .then(literal("edit", EDIT).requires(source -> source.getSender() instanceof Player && may(source, EDIT))
                        .executes(does(sender -> tutorial.edit((Player) sender))))
                .then(literal("save", SAVE)
                        .then(Commands.literal("all").executes(does(sender -> tutorial.save(sender, false)))
                                .then(Commands.literal("confirm").executes(does(sender -> tutorial.save(sender, true)))))
                        .then(station().executes(ready(withStation(tutorial::saveStation)))))
                .then(literal("fix", FIX)
                        .then(Commands.literal("here").requires(source -> source.getSender() instanceof Player)
                                .executes(ready(does(sender -> tutorial.fixHere((Player) sender)))))
                        .then(Commands.literal("all").executes(ready(does(sender -> tutorial.stations().fix(sender, tutorial.stations().all())))))
                        .then(station().executes(ready(withStation((sender, one) -> tutorial.stations().fix(sender, List.of(one)))))))
                .then(literal("reset", SAVE).executes(ready(does(tutorial::reset)))
                        .then(Commands.literal("cancel").executes(does(tutorial::cancelReset))))
                .then(literal("undo", SAVE).executes(does(tutorial::undo)))
                .build();
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(String name, String permission) {
        return Commands.literal(name).requires(source -> may(source, permission));
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> station() {
        return Commands.argument("station", StringArgumentType.word()).suggests((context, builder) -> {
            tutorial.stations().all().stream().map(Station::id).filter(id -> id.startsWith(builder.getRemainingLowerCase()))
                    .forEach(builder::suggest);
            return builder.buildFuture();
        });
    }

    private Command<CommandSourceStack> withStation(BiConsumer<CommandSender, Station> action) {
        return context -> {
            CommandSender sender = context.getSource().getSender();
            String id = StringArgumentType.getString(context, "station");
            tutorial.stations().all().stream().filter(station -> station.id().equalsIgnoreCase(id)).findFirst().ifPresentOrElse(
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
