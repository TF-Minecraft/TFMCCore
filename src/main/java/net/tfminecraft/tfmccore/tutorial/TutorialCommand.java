package net.tfminecraft.tfmccore.tutorial;

import java.util.function.Consumer;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.tfminecraft.tfmccore.Texts;

/** /tutorial for staff: edit mode, saving the clean copy, going back one, and what the last reset did. */
final class TutorialCommand {
    static final String DESCRIPTION = "Tutorial map: status, edit mode, save and undo";
    static final String EDIT = "tfmccore.tutorial.edit";
    static final String SAVE = "tfmccore.tutorial.save";
    static final String STATUS = "tfmccore.tutorial.status";

    private final TutorialServer tutorial;

    TutorialCommand(TutorialServer tutorial) {
        this.tutorial = tutorial;
    }

    LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("tutorial")
                .requires(source -> may(source, EDIT) || may(source, SAVE) || may(source, STATUS))
                .executes(does(sender -> Texts.send(sender, "tutorial.usage")))
                .then(literal("status", STATUS).executes(does(tutorial::status)))
                .then(literal("edit", EDIT).requires(source -> source.getSender() instanceof Player && may(source, EDIT))
                        .executes(does(sender -> tutorial.edit((Player) sender))))
                .then(literal("save", SAVE)
                        .then(Commands.literal("all").executes(does(sender -> tutorial.save(sender, false)))
                                .then(Commands.literal("confirm").executes(does(sender -> tutorial.save(sender, true))))))
                .then(literal("undo", SAVE).executes(does(tutorial::undo)))
                .build();
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(String name, String permission) {
        return Commands.literal(name).requires(source -> may(source, permission));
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
