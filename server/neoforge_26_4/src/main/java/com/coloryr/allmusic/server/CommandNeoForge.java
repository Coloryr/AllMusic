package com.coloryr.allmusic.server;

import com.coloryr.allmusic.server.core.command.CommandEX;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionProviderCheck;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public class CommandNeoForge implements Command<CommandSourceStack> {
    public static CommandNeoForge instance = new CommandNeoForge();

    private static final SuggestionProvider<CommandSourceStack> SUGGESTIONS =
            SuggestionProviders.serverOnly(CommandNeoForge::suggest);

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("music")
                .requires(PermissionProviderCheck.ALWAYS_PASS.cast())
                .executes(this)
                .then(Commands.argument("args", StringArgument.greedyString())
                        .suggests(SUGGESTIONS).executes(this)));
    }

    @Override
    public int run(CommandContext<CommandSourceStack> context) {
        var item = context.getSource();

        var input = context.getInput();
        var temp = input.split(" ");
        var arg = new String[temp.length - 1];
        System.arraycopy(temp, 1, arg, 0, arg.length);

        CommandEX.execute(item, context.getSource().getTextName(), arg);

        return 0;
    }

    private static CompletableFuture<Suggestions> suggest(MinecraftServer server,
                                                          CommandContext<? extends SuggestionContext> context,
                                                          SuggestionsBuilder builder) {
        SuggestionContext source = context.getSource();
        CommandSourceStack stack = source.entity() instanceof ServerPlayer player
                ? player.createCommandSourceStack()
                : server.createCommandSourceStack();

        var input = context.getInput();
        var temp = input.split(" ");
        var arg = new String[input.endsWith(" ") ? temp.length : temp.length - 1];
        System.arraycopy(temp, 1, arg, 0, temp.length - 1);

        builder = builder.createOffset(builder.getInput().lastIndexOf(32) + 1);

        List<String> results = CommandEX.getTabList(stack, stack.getTextName(), arg);

        String remaining = builder.getRemaining().trim();

        for (String s : results) {
            if (s.startsWith(remaining)) {
                builder.suggest(s);
            }
        }

        return builder.buildFuture();
    }
}
