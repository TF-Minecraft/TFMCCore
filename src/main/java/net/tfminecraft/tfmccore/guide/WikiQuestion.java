package net.tfminecraft.tfmccore.guide;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finds what a chat line asks about, if it asks how, where or what something is. Only the words
 * after the asking part count, so "fine. how do i repair my ship" is about "repair my ship".
 *
 * @param words  the words asked about, normalised but not stemmed
 * @param form   how sure the wording is to be a question for a guide
 */
record WikiQuestion(List<String> words, Form form) {

    enum Form {
        /** "how do i ...", "where can i ...": a stray word or two may be off topic. */
        OPEN,
        /** "what is ...", "how long ...": also opens social questions, so every word must fit the page. */
        STRICT,
        /** "can i ...", "do i need to ...": as strict, and one topic word is not enough. */
        YES_NO
    }

    static final int MAX_WORDS = 14;
    private static final int POINTED_WORDS = 7;
    private static final Set<String> POINTERS = Set.of("it", "that", "them", "those", "this", "these", "one");

    private static final Pattern SENTENCES = Pattern.compile("(?<=[.?!;,()\"\\n])|\\s-+\\s");
    private static final Set<String> EMPHASIS = Set.of("tf", "the", "hell", "fuck", "exactly", "even", "tho",
            "just", "actually", "on", "earth", "else", "still", "again", "then", "exctly");
    private static final Set<String> AUXILIARY = Set.of("do", "does", "can", "could", "would", "should", "d");
    private static final Set<String> ASKER = Set.of("i", "we", "you", "u", "ya", "yall", "one", "someone",
            "somebody", "anyone", "people", "ppl", "players");
    private static final Set<String> OTHERS = Set.of("he", "she", "they", "him", "her", "his", "them", "who", "hes", "shes", "theyre");
    /** Somebody's own things: "where can I find your shop" is for the people in chat, not for a guide. */
    private static final Set<String> OWNED = Set.of("your", "ur", "our", "his", "her", "their", "yours", "everyones", "yalls", "yo", "wrong");
    /** Asking other players for something: "can I have a windrider?" */
    private static final Set<String> REQUESTS = Set.of("have", "take", "buy", "borrow", "get", "come", "try", "help", "grab", "ask", "please", "pls", "plz");
    private static final Set<String> PERSONAL = Set.of("have", "keep", "want", "live", "feel", "think", "mean");
    private static final Set<String> NOT_A_THING = Set.of("this", "that", "these", "those", "you", "u", "we", "yall", "with", "up", "still", "next", "new", "going");
    private static final Set<String> ENDS = Set.of("because", "cuz", "bc", "cause", "but", "so", "cus", "apart", "besides", "instead", "unless");
    /** These end what is asked only after its topic: "how do i see if i have a wound" goes on. */
    private static final Set<String> LINKS = Set.of("since", "if", "when", "without", "while");
    private static final Set<String> OPEN_LEADS = Set.of("idk", "dunno", "wondering", "wonder", "forgot", "forget", "explain", "ik");
    private static final Set<String> TELLING = Set.of("tell", "show", "teach");
    private static final Set<String> KNOWING = Set.of("know", "knows", "sure", "clue", "idea", "remember", "figure", "understand");
    private static final Set<String> UNSURE = Set.of("no", "not", "dont", "cant", "zero", "anyone", "anybody", "someone",
            "somebody", "one", "does", "do", "didnt", "wanna", "never", "any", "trying", "need");

    /** Everything a chat line asks, in order; empty for a line that asks nothing. */
    static List<WikiQuestion> in(String message) {
        List<WikiQuestion> found = new ArrayList<>();
        List<String> said = new ArrayList<>();
        for (String sentence : SENTENCES.split(message)) {
            List<String> words = WikiWords.split(sentence);
            boolean marked = sentence.indexOf('?') >= 0;
            for (int i = 0; i < words.size(); i++) {
                WikiQuestion question = at(words, i, marked);
                if (question != null && question.pointsBack()) {
                    question = new WikiQuestion(said.subList(Math.max(0, said.size() - POINTED_WORDS), said.size()).stream().toList(), Form.STRICT);
                }
                if (question != null && !question.words.isEmpty()) {
                    found.add(question);
                }
                said.add(words.get(i));
            }
        }
        return found;
    }

    /** "i have a skill point, how do i spend it" is about the words before the question. */
    private boolean pointsBack() {
        return words.stream().anyMatch(POINTERS::contains) && words.stream().allMatch(word -> WikiWords.FILLER.contains(WikiWords.stem(word)));
    }

    private static WikiQuestion at(List<String> words, int i, boolean marked) {
        int next = skipEmphasis(words, i + 1);
        String after = word(words, next);
        return switch (words.get(i)) {
            case "how", "hows", "howd" -> how(words, i, next, after, marked);
            case "where", "wheres" -> where(words, i, next, after);
            case "what", "whats" -> marked || i < 3 || asked(words, i) ? what(words, i, next, after) : null;
            case "way" -> i > 0 && Set.of("a", "any").contains(words.get(i - 1)) && Set.of("to", "of", "for", "i", "we", "you").contains(after)
                    && (marked || inverted(words, i, "there") || asked(words, i)) ? clause(words, next + 1, Form.OPEN) : null;
            case "possible" -> after.equals("to") && (marked || inverted(words, i, "it") || asked(words, i)) ? clause(words, next + 1, Form.OPEN) : null;
            case "can" -> marked && i < 3 && can(words, next, after) ? clause(words, next + 1, Form.YES_NO) : null;
            case "do", "does" -> marked && i < 3 && ASKER.contains(after) && Set.of("need", "have").contains(word(words, next + 1))
                    && word(words, next + 2).equals("to") ? clause(words, next + 3, Form.YES_NO) : null;
            case "know" -> after.equals("if") && asked(words, i + 1) ? clause(words, next + 1, Form.STRICT) : null;
            default -> null;
        };
    }

    /** "is there a way" asks, "there is a way" tells. */
    private static boolean inverted(List<String> words, int before, String subject) {
        return words.subList(0, before).contains(subject) && words.subList(0, words.indexOf(subject)).contains("is");
    }

    /** "can you ..." asks somebody a favour; "can i ..." is a question unless it asks for something. */
    private static boolean can(List<String> words, int next, String subject) {
        return Set.of("i", "we", "one").contains(subject) && !REQUESTS.contains(word(words, next + 1));
    }

    private static WikiQuestion how(List<String> words, int i, int next, String after, boolean marked) {
        if (AUXILIARY.contains(after)) {
            return byAsker(words, skipEmphasis(words, next + 1));
        }
        if (after.equals("doi") || after.equals("doyou")) {
            return clause(words, next + 1, Form.OPEN);
        }
        if (after.equals("to") || ASKER.contains(after)) {
            return i == 0 && (marked || after.equals("to")) || asked(words, i) ? clause(words, next + 1, Form.OPEN) : null;
        }
        if (after.equals("long")) {
            return (marked || i < 3 || asked(words, i)) && !Set.of("have", "are", "were", "you").contains(word(words, next + 1))
                    ? clause(words, next + 1, Form.STRICT) : null;
        }
        return Set.of("much", "many").contains(after) && (marked || i < 3 || asked(words, i)) && words.stream().anyMatch(Set.of("cost", "costs", "max", "price")::contains)
                ? clause(words, next + 1, Form.STRICT) : null;
    }

    /** "... do i breed horses", but not "... does he ..." or "... do you live". */
    private static WikiQuestion byAsker(List<String> words, int subject) {
        int verb = skipEmphasis(words, ASKER.contains(word(words, subject)) ? subject + 1 : subject);
        return OTHERS.contains(word(words, subject)) || PERSONAL.contains(word(words, verb)) ? null : clause(words, verb, Form.OPEN);
    }

    private static WikiQuestion where(List<String> words, int i, int next, String after) {
        if (words.subList(i, words.size()).stream().anyMatch(OWNED::contains)) {
            return null;
        }
        if (AUXILIARY.contains(after)) {
            return byAsker(words, skipEmphasis(words, next + 1));
        }
        if (after.equals("to") || ASKER.contains(after)) {
            return i == 0 && after.equals("to") || asked(words, i) ? clause(words, next + 1, Form.OPEN) : null;
        }
        return null;
    }

    private static WikiQuestion what(List<String> words, int i, int next, String after) {
        if (AUXILIARY.contains(after)) {
            String subject = word(words, next + 1);
            // "what do i need for ..." asks how; "what do you think of ..." does not
            boolean asker = ASKER.contains(subject);
            return OTHERS.contains(subject) || asker && !Set.of("need", "use", "do", "get").contains(word(words, next + 2)) ? null
                    : clause(words, next + (asker ? 2 : 1), Form.STRICT);
        }
        return (Set.of("is", "are").contains(after) || words.get(i).equals("whats")) && !words.contains("my")
                && !NOT_A_THING.contains(word(words, next)) && !NOT_A_THING.contains(word(words, next + 1))
                && !after.endsWith("ing") ? clause(words, next, Form.STRICT) : null;
    }

    /** Whether the words before position i ask or wonder, rather than tell ("he knows how to ..."). */
    private static boolean asked(List<String> words, int i) {
        List<String> before = words.subList(Math.max(0, i - 7), i);
        for (int at = before.size() - 1; at >= 0; at--) {
            String word = before.get(at);
            List<String> lead = before.subList(0, at);
            if (OPEN_LEADS.contains(word)) {
                // "let me explain how ..." offers an answer
                return !hasOther(lead) && !(word.equals("explain") && offered(lead));
            }
            if (TELLING.contains(word)) {
                return at + 1 < before.size() && Set.of("me", "us").contains(before.get(at + 1)) && !lead.contains("will");
            }
            if (KNOWING.contains(word)) {
                boolean statement = lead.size() > 1 && Set.of("you", "u", "yall").contains(lead.get(lead.size() - 2))
                        && Set.of("dont", "didnt", "wont").contains(lead.getLast()) && !lead.contains("if")
                        || lead.size() > 1 && lead.getLast().equals("do") && lead.get(lead.size() - 2).equals("i");
                return !hasOther(lead) && !statement && lead.stream().anyMatch(UNSURE::contains);
            }
        }
        return false;
    }

    /** "let me explain", "i can explain" and the like. */
    private static boolean offered(List<String> lead) {
        int last = lead.size() - 1;
        int speaker = last > 0 && Set.of("can", "will").contains(lead.get(last)) ? last - 1 : last;
        return speaker >= 0 && Set.of("me", "i", "ill").contains(lead.get(speaker));
    }

    private static boolean hasOther(List<String> lead) {
        return lead.stream().anyMatch(OTHERS::contains);
    }

    /** The words from a position up to a joining word such as "because" or "but". */
    private static WikiQuestion clause(List<String> words, int from, Form form) {
        int start = Math.min(from, words.size());
        int end = start;
        boolean topic = false;
        while (end < words.size() && end - start < MAX_WORDS && !ENDS.contains(words.get(end))
                && !(topic && LINKS.contains(words.get(end)))) {
            topic |= !WikiWords.FILLER.contains(WikiWords.stem(words.get(end)));
            end++;
        }
        List<String> asked = List.copyOf(words.subList(start, end));
        return form != Form.OPEN && asked.stream().anyMatch(OWNED::contains) ? null : new WikiQuestion(asked, form);
    }

    private static int skipEmphasis(List<String> words, int from) {
        int at = from;
        while (at < words.size() && EMPHASIS.contains(words.get(at))) {
            at++;
        }
        return at;
    }

    private static String word(List<String> words, int at) {
        return at < words.size() ? words.get(at) : "";
    }
}
