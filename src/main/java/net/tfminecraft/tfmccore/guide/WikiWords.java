package net.tfminecraft.tfmccore.guide;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Turns wiki text and chat into comparable words: no accents, case, plurals or verb endings. */
final class WikiWords {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern APOSTROPHES = Pattern.compile("['’`´]");
    private static final Pattern OTHER = Pattern.compile("[^a-z0-9]+");

    /** Words with a stem the rules below would miss, and spellings the wiki writes one way only. */
    private static final Map<String, String> IRREGULAR = Map.ofEntries(
            Map.entry("alias", "alias"), Map.entry("aliases", "alias"), Map.entry("armour", "armor"), Map.entry("armours", "armor"), Map.entry("colour", "color"),
            Map.entry("colours", "color"), Map.entry("coloured", "color"), Map.entry("jewellery", "jewelry"),
            Map.entry("leaves", "leaf"), Map.entry("leafs", "leaf"), Map.entry("wolves", "wolf"),
            Map.entry("knives", "knife"), Map.entry("grey", "gray"), Map.entry("archeology", "archaeology"),
            Map.entry("died", "die"), Map.entry("dying", "die"), Map.entry("dies", "die"),
            Map.entry("dead", "die"), Map.entry("death", "die"), Map.entry("deaths", "die"),
            Map.entry("broke", "break"), Map.entry("broken", "break"), Map.entry("dailies", "daily"),
            Map.entry("lying", "lie"), Map.entry("laying", "lay"), Map.entry("horseback", "horse"),
            Map.entry("flying", "fly"), Map.entry("thieves", "thief"), Map.entry("mats", "material"),
            Map.entry("mins", "minute"), Map.entry("distill", "distil"), Map.entry("staves", "staff"),
            Map.entry("axes", "axe"), Map.entry("pickaxes", "pickaxe"),
            Map.entry("veggies", "vegetable"), Map.entry("veggie", "vegetable"), Map.entry("veg", "vegetable"),
            Map.entry("moulds", "mold"), Map.entry("mould", "mold"), Map.entry("using", "use"));

    /** Words that carry no topic, already stemmed. They never count for or against a match. */
    static final Set<String> FILLER = stems("""
            a able about acquire activate actually again all allocate also am an and any anybody anymore
            anyone anything anyway are around as ask at away back bc be because been before behind being
            best better bit bro bruh btw but by came can cannot cant certain chance chat check come
            command commands confusing correctly could craft crafting create current currently cuz dat
            day did didnt different directly do doe does doesnt doing done dont dude each easier easiest
            easy either else em enable etc even ever every everyone everything exact exactly fail
            failing fast faster fastest feature few find first for from fuck fucking funny game genq
            genuinely get gets getting give go god goes going gonna good got gotta guess guy guys had
            haha harder has have havent having hell help her here hey hi him his hmm hold how however
            hows hte i id idk if ig ik ill im in ingame instead into irl is isee isnt it item its ive
            just keep kind kinda know last later learn let like lil lmao lmfao lol long lot made make
            making man manually many may maybe me mean mechanic mechanics minecraft more most much must
            my name need needed new next nice no normal normally not now nvm obtain of off oh ok okay
            omg on once one ones only open or other ou our out over own part people person place please
            pls plugin plz possible ppl properly put question quick quicker quickly rather real really
            regular restore right rn same say see server set should show simple so sob some somebody
            someone someones something somewhere sorry sort special specific spend start still stuff
            successfully supposed sure system take teach teh tell tf tfmc than that thats the their them
            then there these thing things thingy think this those though through time to today together
            too tried try trying type u uh uhh uhhh um until up ur us use used user usually very via
            view wait wanna want was way ways we well were what whatever whats when where wheres which
            while who whole why will wit with without wont work worked works would wrong wtf xd y ya
            yall yeah yer yes yet yo you your yourself""");

    private WikiWords() {
    }

    /** The words of a text in order, normalised but not stemmed. */
    static List<String> split(String text) {
        String plain = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
        plain = APOSTROPHES.matcher(plain).replaceAll("").toLowerCase(Locale.ROOT);
        plain = OTHER.matcher(plain).replaceAll(" ").strip();
        return plain.isEmpty() ? List.of() : Arrays.asList(plain.split(" "));
    }

    /** The stems of a text in order. */
    static List<String> stemmed(String text) {
        return split(text).stream().map(WikiWords::stem).toList();
    }

    static Set<String> stems(String text) {
        return new HashSet<>(stemmed(text));
    }

    /** A light stem: plurals and -ing/-ed endings, so "injuries" and "injury" meet. */
    static String stem(String word) {
        String known = IRREGULAR.get(word);
        if (known != null) {
            return known;
        }
        int length = word.length();
        if (length > 4 && word.endsWith("ies")) {
            return word.substring(0, length - 3) + "y";
        }
        if (length > 4 && (word.endsWith("sses") || word.endsWith("shes") || word.endsWith("ches") || word.endsWith("xes"))) {
            return word.substring(0, length - 2);
        }
        if (length > 3 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            return word.substring(0, length - 1);
        }
        if (length > 5 && word.endsWith("ing")) {
            return withoutEnding(word.substring(0, length - 3));
        }
        if (length > 4 && word.endsWith("ed") && !word.endsWith("eed")) {
            return withoutEnding(word.substring(0, length - 2));
        }
        return word;
    }

    /** "sitt" is sit, "breed" stays, and "forg" gets its e back. */
    private static String withoutEnding(String base) {
        int length = base.length();
        char last = base.charAt(length - 1);
        if (length > 3 && last == base.charAt(length - 2) && "lszeo".indexOf(last) < 0) {
            return base.substring(0, length - 1);
        }
        boolean silentE = length > 2 && "aeiou".indexOf(last) < 0 && "cgsuvz".indexOf(last) >= 0
                && last != base.charAt(length - 2) && !base.endsWith("ng");
        return silentE ? base + "e" : base;
    }

    /**
     * Whether two words are one typo apart (two for long words): a wrong, missing, extra or swapped
     * letter. Short words need more than one wrong letter to be a typo: "blink" is not "blind".
     */
    static boolean similar(String typed, String word) {
        if (typed.length() < 6 && typed.length() == word.length()) {
            return swapped(typed, word);
        }
        int allowed = Math.min(typed.length(), word.length()) >= 8 ? 2 : 1;
        if (Math.abs(typed.length() - word.length()) > allowed) {
            return false;
        }
        int[] beforeLast = new int[word.length() + 1];
        int[] last = new int[word.length() + 1];
        for (int j = 0; j <= word.length(); j++) {
            last[j] = j;
        }
        for (int i = 1; i <= typed.length(); i++) {
            int[] row = new int[word.length() + 1];
            row[0] = i;
            for (int j = 1; j <= word.length(); j++) {
                int cost = typed.charAt(i - 1) == word.charAt(j - 1) ? 0 : 1;
                row[j] = Math.min(Math.min(row[j - 1], last[j]) + 1, last[j - 1] + cost);
                if (i > 1 && j > 1 && typed.charAt(i - 1) == word.charAt(j - 2) && typed.charAt(i - 2) == word.charAt(j - 1)) {
                    row[j] = Math.min(row[j], beforeLast[j - 2] + 1);
                }
            }
            beforeLast = last;
            last = row;
        }
        return last[word.length()] <= allowed;
    }

    private static boolean swapped(String typed, String word) {
        for (int i = 0; i + 1 < typed.length(); i++) {
            if (typed.charAt(i) != word.charAt(i)) {
                return (typed.substring(0, i) + typed.charAt(i + 1) + typed.charAt(i) + typed.substring(i + 2)).equals(word);
            }
        }
        return false;
    }
}
