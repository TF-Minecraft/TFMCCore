package net.tfminecraft.tfmccore.guide;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.gson.JsonParseException;
import com.google.gson.stream.JsonReader;

/**
 * The wiki's search index, reduced to what answering needs: links, titles and which words each
 * section holds. It never changes once built, so any thread can search it.
 */
final class WikiIndex {

    /** One wiki section a player can be sent to; path is what follows the wiki's base address. */
    record Entry(String path, String title) {}

    private record Phrase(Set<String> words, int entry, boolean curated, boolean product) {}

    static final int MAX_ENTRIES = 20_000;
    /** The place of phrases the wiki is known not to answer. */
    private static final int NO_ENTRY = -1;
    private static final int MAX_TEXT = 200_000;
    /** Only plain wiki paths become links; anything else in the index is dropped. */
    private static final Pattern PATH = Pattern.compile("/wiki(?:/[A-Za-z0-9_%.~-]+)*(?:#[A-Za-z0-9_%.~-]+)?");
    /** Item-like pages: their name must be asked for in full, and only getting or using them fits. */
    private static final Pattern THING = Pattern.compile("/(?:items|materials|vehicles|stations|musical-instruments)/.+");
    private static final Pattern RECIPES = Pattern.compile("/stations/[^#]+#recipes");
    private static final Set<String> OBTAINING = Set.of("make", "craft", "get", "find", "obtain", "buy", "farm", "acquire", "collect", "produce");
    private static final Set<String> MAKING = Set.of("make", "craft", "get", "find", "obtain", "build", "buy", "farm", "use", "need", "have",
            "smelt", "produce", "acquire", "collect", "recipe", "made", "do", "work", "mine", "cost", "material", "gather", "grow");

    private final Entry[] entries;
    /** The first entry of the page each entry belongs to, and the first entry after that page. */
    private final int[] pageStart;
    private final int[] pageEnd;
    private final Set<String>[] titleWords;
    private final Map<String, int[]> holders;
    private final Map<String, List<Phrase>> phrases;
    private final Set<String> phraseWords;

    static WikiIndex read(Reader json, Map<String, List<String>> keywords, List<String> unanswered) throws IOException {
        List<String[]> rows = new ArrayList<>();
        try (JsonReader reader = new JsonReader(json)) {
            reader.beginArray();
            while (reader.hasNext()) {
                Map<String, String> row = new HashMap<>();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    switch (name) {
                        case "href", "pageTitle", "sectionTitle", "text" -> row.put(name, reader.nextString());
                        default -> reader.skipValue();
                    }
                }
                reader.endObject();
                String href = row.getOrDefault("href", "");
                String page = clean(row.get("pageTitle"));
                if (PATH.matcher(href).matches() && !page.isEmpty()) {
                    String text = row.getOrDefault("text", "");
                    rows.add(new String[] {href.substring("/wiki".length()), page, clean(row.get("sectionTitle")),
                            text.substring(0, Math.min(text.length(), MAX_TEXT))});
                }
                if (rows.size() > MAX_ENTRIES) {
                    throw new IOException("more than " + MAX_ENTRIES + " entries");
                }
            }
            reader.endArray();
        } catch (IllegalStateException | NumberFormatException | JsonParseException malformed) {
            throw new IOException("not a wiki search index: " + malformed.getMessage(), malformed);
        }
        if (rows.isEmpty()) {
            throw new IOException("no wiki pages in it");
        }
        rows.sort(Comparator.comparing((String[] row) -> page(row[0])).thenComparing(row -> row[0]));
        return new WikiIndex(rows, keywords, unanswered);
    }

    private static String clean(String title) {
        return title == null ? "" : title.replaceAll("[\\p{Cntrl}§\\s]+", " ").strip();
    }

    private static String page(String path) {
        int anchor = path.indexOf('#');
        return anchor < 0 ? path : path.substring(0, anchor);
    }

    @SuppressWarnings("unchecked")
    private WikiIndex(List<String[]> rows, Map<String, List<String>> keywords, List<String> unanswered) {
        int count = rows.size();
        entries = new Entry[count];
        pageStart = new int[count];
        pageEnd = new int[count];
        titleWords = new Set[count];
        Map<String, List<Integer>> postings = new HashMap<>();
        Map<String, Integer> paths = new HashMap<>();
        Map<String, String> pooled = new HashMap<>();
        Map<String, Integer> sections = new HashMap<>();
        for (int i = 0; i < count; i++) {
            String[] row = rows.get(i);
            boolean thing = THING.matcher(row[0]).matches();
            entries[i] = new Entry(row[0], row[2].isEmpty() || thing ? row[1] : row[1] + ": " + row[2]);
            pageStart[i] = i > 0 && page(rows.get(i - 1)[0]).equals(page(row[0])) ? pageStart[i - 1] : i;
            for (int j = pageStart[i]; j <= i; j++) {
                pageEnd[j] = i + 1;
            }
            paths.putIfAbsent(row[0], i);
            sections.merge(row[2], 1, Integer::sum);
            Set<String> title = new HashSet<>();
            for (String word : WikiWords.stemmed(row[1] + " " + row[2])) {
                title.add(pooled.computeIfAbsent(word, same -> same));
            }
            titleWords[i] = Set.copyOf(title);
            title.addAll(WikiWords.stemmed(row[3]));
            for (String word : title) {
                postings.computeIfAbsent(word, first -> new ArrayList<>()).add(i);
            }
        }
        holders = new HashMap<>(postings.size() * 2);
        postings.forEach((word, held) -> holders.put(pooled.getOrDefault(word, word), held.stream().mapToInt(Integer::intValue).toArray()));
        phrases = new HashMap<>();
        phraseWords = new HashSet<>();
        Set<String> titles = new HashSet<>();
        rows.forEach(row -> titles.add(row[1]));
        keywords.forEach((path, list) -> {
            Integer entry = paths.get(path);
            if (entry != null) {
                list.forEach(phrase -> addPhrase(WikiWords.stems(phrase), entry, true, false));
            }
        });
        unanswered.forEach(phrase -> addPhrase(WikiWords.stems(phrase), NO_ENTRY, true, false));
        for (int i = 0; i < count; i++) {
            String[] row = rows.get(i);
            if (pageStart[i] == i && !row[0].isEmpty()) {
                addPhrase(WikiWords.stems(row[1]), i, false, false);
            } else if (RECIPES.matcher(row[0]).matches()) {
                for (String product : products(row[3], row[1])) {
                    if (!titles.contains(product)) {
                        addPhrase(WikiWords.stems(product), i, false, true);
                    }
                }
            } else if (sections.get(row[2]) == 1) {
                addPhrase(WikiWords.stems(row[2]), i, false, false);
            }
        }
    }

    /**
     * What a crafting station makes that has no page of its own, such as Arrow or Sand. Its section
     * reads "Arrow Forester Station Crafting time: ... → Arrow 64 String Forester Station ...", so a
     * product is what stands both before a station name and after the arrow that follows it.
     */
    private static List<String> products(String text, String station) {
        List<String> found = new ArrayList<>();
        String[] recipes = text.split(Pattern.quote(station) + " (?:Requires|Crafting time)");
        for (int i = 0; i + 1 < recipes.length; i++) {
            String name = afterArrow(recipes[i]);
            String made = afterArrow(recipes[i + 1]);
            while (!name.isEmpty() && !made.startsWith(name)) {
                int space = name.indexOf(' ');
                name = space < 0 ? "" : name.substring(space + 1);
            }
            if (!name.isEmpty()) {
                found.add(name);
            }
        }
        return found;
    }

    private static String afterArrow(String recipe) {
        return recipe.substring(recipe.lastIndexOf('→') + 1).strip();
    }

    private void addPhrase(Set<String> words, int entry, boolean curated, boolean product) {
        if (words.isEmpty() || !curated && WikiWords.FILLER.containsAll(words)) {
            return;
        }
        Phrase phrase = new Phrase(Set.copyOf(words), entry, curated, product);
        // Filed under its longest word, so a line only looks at phrases it could complete
        String key = words.stream().max(Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder())).orElseThrow();
        phrases.computeIfAbsent(key, first -> new ArrayList<>(1)).add(phrase);
        phraseWords.addAll(words);
    }

    int size() {
        return entries.length;
    }

    /** Keyword paths the wiki no longer has. */
    List<String> missing(Collection<String> wanted) {
        Set<String> known = new HashSet<>();
        for (Entry entry : entries) {
            known.add(entry.path);
        }
        return wanted.stream().filter(path -> !known.contains(path)).toList();
    }

    /** The one section that clearly answers a chat line, or empty when it asks nothing the wiki names. */
    Optional<Entry> answer(String message) {
        Entry best = null;
        double bestScore = 0;
        for (WikiQuestion question : WikiQuestion.in(message)) {
            Set<String> asked = known(question.words());
            for (Phrase phrase : matching(asked)) {
                double score = phrase.entry == NO_ENTRY ? phrase.words.size() + 2 : score(phrase, asked, question);
                if (score > bestScore) {
                    bestScore = score;
                    best = phrase.entry == NO_ENTRY ? null : entries[phrase.entry];
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private List<Phrase> matching(Set<String> asked) {
        List<Phrase> found = new ArrayList<>();
        for (String word : asked) {
            for (Phrase phrase : phrases.getOrDefault(word, List.of())) {
                if (asked.containsAll(phrase.words)) {
                    found.add(phrase);
                }
            }
        }
        return found;
    }

    /** More matched words win. Zero when the question has words the page never mentions. */
    private double score(Phrase phrase, Set<String> asked, WikiQuestion question) {
        boolean thing = THING.matcher(entries[phrase.entry].path).matches();
        int unknown = 0;
        int unmatched = 0;
        double matched = phrase.curated ? 0.5 : 0;
        int left = phrase.words.size();
        for (String word : asked) {
            left -= phrase.words.contains(word) ? 1 : 0;
            // A name or slang after the topic ("how do i make bread mister") changes nothing
            if (left == 0 && !holders.containsKey(word)) {
                continue;
            }
            boolean filler = WikiWords.FILLER.contains(word);
            if (phrase.words.contains(word)) {
                matched += filler ? 0.5 : 1;
            } else if (!filler) {
                unmatched++;
            }
            if (word.length() > 1 && !phrase.words.contains(word) && !filler && !(thing && MAKING.contains(word))
                    && !Character.isDigit(word.charAt(0)) && !onPage(word, phrase.entry)) {
                unknown++;
            }
        }
        int allowed = question.form() != WikiQuestion.Form.OPEN || thing ? 0 : Math.max(0, phrase.words.size() - 2);
        if (phrase.product && Collections.disjoint(asked, OBTAINING)) {
            return 0;
        }
        if (question.form() == WikiQuestion.Form.YES_NO && phrase.words.size() == 1 && !thing) {
            return 0;
        }
        if (!phrase.curated && !thing && phrase.words.size() == 1) {
            return 0;
        }
        return unknown > allowed ? 0 : Math.max(0.1, matched - unmatched * 0.3 - unknown * 0.3);
    }

    private boolean onPage(String word, int entry) {
        int[] held = holders.get(word);
        if (held == null) {
            return false;
        }
        int at = Arrays.binarySearch(held, pageStart[entry]);
        int first = at < 0 ? -at - 1 : at;
        return first < held.length && held[first] < pageEnd[entry];
    }

    /** Stems of the typed words, with two halves of a known word joined and small typos corrected. */
    private Set<String> known(List<String> typed) {
        List<String> stems = typed.stream().map(WikiWords::stem).toList();
        Set<String> known = new LinkedHashSet<>();
        for (int i = 0; i < stems.size(); i++) {
            String word = stems.get(i);
            if (i + 1 < stems.size() && phraseWords.contains(typed.get(i) + stems.get(i + 1))
                    && !(phraseWords.contains(word) && phraseWords.contains(stems.get(i + 1)))) {
                known.add(typed.get(i) + stems.get(i + 1));
                i++;
            } else {
                known.add(corrected(word));
            }
        }
        return known;
    }

    private String corrected(String word) {
        if (word.length() < 5 || phraseWords.contains(word) || holders.containsKey(word) || WikiWords.FILLER.contains(word)) {
            return word;
        }
        return phraseWords.stream()
                .filter(phrase -> phrase.length() > 3 && (word.length() > 5 || phrase.charAt(0) == word.charAt(0)) && WikiWords.similar(word, phrase))
                .min(Comparator.comparing((String phrase) -> phrase.charAt(0) != word.charAt(0)).thenComparing(Comparator.naturalOrder()))
                .orElse(word);
    }

    /** The best sections for the words after /guide, one per page. */
    List<Entry> search(String typed, int limit) {
        List<String> split = WikiWords.split(typed);
        Set<String> all = known(split.subList(0, Math.min(split.size(), WikiQuestion.MAX_WORDS)));
        Set<String> wanted = new HashSet<>(all);
        wanted.removeAll(WikiWords.FILLER);
        double[] scores = new double[entries.length];
        double[] covered = new double[entries.length];
        // Words such as "how to craft" alone find nothing, unless they are a listed phrase
        double total = wanted.isEmpty() ? 1 : 0;
        for (String word : wanted) {
            int[] held = holders.getOrDefault(word, new int[0]);
            double weight = Math.log(1 + (double) entries.length / (held.length + 1));
            total += weight;
            for (int entry : held) {
                covered[entry] += weight;
                scores[entry] += weight * (titleWords[entry].contains(word) ? 6 : 1);
            }
        }
        for (Phrase phrase : matching(all)) {
            if (phrase.entry == NO_ENTRY) {
                continue;
            }
            scores[phrase.entry] += 25.0 * phrase.words.size() * (phrase.curated ? 2 : 1);
            covered[phrase.entry] = Math.max(covered[phrase.entry], total * 0.75);
        }
        Map<Integer, Integer> bestOfPage = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i++) {
            double share = covered[i] / total;
            scores[i] = share < 0.6 ? 0 : scores[i] * share * share;
            if (scores[i] > 0 && scores[i] > scores[bestOfPage.getOrDefault(pageStart[i], i)] - (bestOfPage.containsKey(pageStart[i]) ? 0 : 1)) {
                bestOfPage.put(pageStart[i], i);
            }
        }
        return bestOfPage.values().stream().sorted(Comparator.comparingDouble((Integer i) -> -scores[i]).thenComparing(i -> i))
                .limit(limit).map(i -> entries[i]).toList();
    }
}
