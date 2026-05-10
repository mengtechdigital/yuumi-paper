package com.yuumi.util;

import org.bukkit.ChatColor;

import java.util.Map;

/**
 * Legacy ampersand-code colour + {key} template helper. Adventure isn't
 * pulled in deliberately — message files stay in the &-code format admins
 * are used to.
 */
public final class Text {

    private Text() {}

    public static String legacy(String s) {
        if (s == null) return "";
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    public static String render(String template, Map<String, String> replacements) {
        if (template == null) return "";
        String out = template;
        for (Map.Entry<String, String> e : replacements.entrySet()) {
            out = out.replace("{" + e.getKey() + "}",
                    e.getValue() == null ? "" : e.getValue());
        }
        return legacy(out);
    }
}
