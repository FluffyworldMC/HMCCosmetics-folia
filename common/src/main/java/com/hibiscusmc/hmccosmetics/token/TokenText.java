package com.hibiscusmc.hmccosmetics.token;

import me.lojosho.hibiscuscommons.util.AdventureUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TokenText {
    private static final String LEGACY_CODES = "0123456789abcdefklmnor";
    private static final List<String> TAGS = List.of(
            "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
            "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white",
            "obfuscated", "bold", "strikethrough", "underlined", "italic", "reset");

    // Match complete MiniMessage tags first so their arguments are not rewritten.
    private static final Pattern CODES = Pattern.compile(
            "<(?:\\\\.|\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|[^<>\"'\\\\])*>|&(#[0-9a-f]{6}|[0-9a-fk-or])",
            Pattern.CASE_INSENSITIVE);

    private TokenText() {}

    static Component format(String text, TagResolver tags) {
        return parse(text, tags).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    static Component parse(String text, TagResolver tags) {
        String miniMessage = CODES.matcher(text).replaceAll(match -> {
            String code = match.group(1);
            if (code == null) return Matcher.quoteReplacement(match.group());
            code = code.toLowerCase(Locale.ROOT);
            String tag = code.startsWith("#") ? code : TAGS.get(LEGACY_CODES.indexOf(code));
            return "<" + tag + ">";
        });
        return AdventureUtils.MINI_MESSAGE.deserialize(miniMessage, tags);
    }
}
