package com.hzy.aidstudio;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Reads one HD key token up to whitespace so protocol keys may contain #, : and / without quotes.
 * Semantic validation (character set, length, .. and leading . or / guards) is done by HdSourceStore.
 */
public final class HdKeyArgument implements ArgumentType<String> {
    public static final HdKeyArgument HD_KEY = new HdKeyArgument();
    private static final SimpleCommandExceptionType MISSING_KEY =
            new SimpleCommandExceptionType(Component.literal("缺少高清源 key"));

    private HdKeyArgument() {
    }

    public static String getKey(CommandContext<?> ctx, String name) {
        return ctx.getArgument(name, String.class);
    }

    @Override
    public String parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        while (reader.canRead() && !Character.isWhitespace(reader.peek())) reader.skip();
        if (reader.getCursor() == start) throw MISSING_KEY.createWithContext(reader);
        return reader.getString().substring(start, reader.getCursor());
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        return Suggestions.empty();
    }

    @Override
    public Collection<String> getExamples() {
        return List.of("material_0", "desk_3#0", "blocks/clay");
    }
}
