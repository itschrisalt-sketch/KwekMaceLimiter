package xyz.kweknation.mace;

import java.util.Locale;

public final class SmallCaps {
    private static final String MAP = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";

    private SmallCaps() {}

    public static String of(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (char c : input.toLowerCase(Locale.ROOT).toCharArray()) {
            if (c >= 'a' && c <= 'z') sb.append(MAP.charAt(c - 'a'));
            else sb.append(c);
        }
        return sb.toString();
    }
}
