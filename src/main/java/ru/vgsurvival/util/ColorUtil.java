package ru.vgsurvival.util;

import org.bukkit.ChatColor;

/** Translates {@code &}-prefixed color codes to Bukkit {@link ChatColor}. */
public final class ColorUtil {

    private ColorUtil() {}

    public static String colorize(String text) {
        if (text == null || text.isEmpty()) return "";
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    public static String strip(String text) {
        return ChatColor.stripColor(colorize(text));
    }
}
