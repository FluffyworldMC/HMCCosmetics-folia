package com.hibiscusmc.hmccosmetics.token;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TokenTextTest {
    @Test
    void mixesLegacyHexAndNamedColorsWithMiniMessageAndPlaceholders() {
        TagResolver name = Placeholder.component("cosmetic_name", Component.text("Acorn Lantern"));
        assertFormatted("<#fcd05c>โทเคน <white>• <light_purple><cosmetic_name>",
                "&#FCD05Cโทเคน &f• <light_purple><cosmetic_name>", name);
    }

    @Test
    void usesUprightTextByDefaultAndHonorsExplicitItalic() {
        assertEquals(TextDecoration.State.FALSE, TokenText.format("คลิกขวา", TagResolver.empty())
                .decoration(TextDecoration.ITALIC));
        assertFormatted("<italic>คลิกขวา", "&oคลิกขวา", TagResolver.empty());
        assertFormatted("<!italic>คลิกขวา", "<!italic>คลิกขวา", TagResolver.empty());
    }

    @Test
    void preservesMiniMessageTagArgumentsWhenConvertingLegacyText() {
        assertFormatted("<click:run_command:'/say &f'><gold>Text</click>",
                "<click:run_command:'/say &f'>&6Text</click>", TagResolver.empty());
    }

    private void assertFormatted(String expected, String input, TagResolver tags) {
        assertEquals(MiniMessage.miniMessage().deserialize(expected, tags)
                        .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE),
                TokenText.format(input, tags));
    }
}
