package net.tfminecraft.tfmccore.stones;

import java.util.ArrayList;
import java.util.List;

public final class LorestoneConfig {

    public static String lorestonePath = "m.consumable.lorestone";
    public static String namestonePath = "m.consumable.namestone";
    public static List<String> blacklist = new ArrayList<>(List.of("v.bedrock"));
    public static int maxLength = 100;
    public static int promptTimeoutSeconds = 60;
    public static int maxLoreLines = 10;

    private LorestoneConfig() {}
}
