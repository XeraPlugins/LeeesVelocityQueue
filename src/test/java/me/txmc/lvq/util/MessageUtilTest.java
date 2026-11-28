package me.txmc.lvq.util;

import com.velocitypowered.api.command.CommandSource;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MessageUtilTest {
    @Test
    void convertsLegacyCodesInOnePass() {
        assertEquals("<gold>Position: <bold>5", MessageUtil.convertToMiniMessageFormat("&6Position: &l5"));
        assertEquals("<green>ok<reset>", MessageUtil.convertToMiniMessageFormat("&Aok&R"));
        assertEquals("<#FF00aa>hex", MessageUtil.convertToMiniMessageFormat("&#FF00aahex"));
        assertEquals("&#GG0000 & &z", MessageUtil.convertToMiniMessageFormat("&#GG0000 & &z"));
        assertEquals("plain", MessageUtil.convertToMiniMessageFormat("plain"));
    }

    @Test
    void literalPercentAndMissingArgumentsDoNotThrow() {
        CommandSource source = mock(CommandSource.class);
        MessageUtil.sendMessage(source, "&a100% full");
        MessageUtil.sendMessage(source, "&aPosition %d");
        verify(source, times(2)).sendMessage(any(Component.class));
    }

    @Test
    void emptyOrMissingMessagesAreSkipped() {
        CommandSource source = mock(CommandSource.class);
        MessageUtil.sendMessage(source, "");
        MessageUtil.sendMessage(source, null);
        verifyNoInteractions(source);
    }

    @Test
    void formatsArgumentsWhenGiven() {
        assertEquals("Position 3", MessageUtil.format("Position %d", 3));
    }
}
