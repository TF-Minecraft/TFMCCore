package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/** The stations by topic, in the order visitors see them: what comes next, and which station a few words mean. */
final class Course {
    record Topic(String name, Icon icon, List<Station> stations) {}

    /** Shorter words only count when they are the same. */
    private static final int PART = 3;

    private final List<Station> all;
    private final List<Topic> topics = new ArrayList<>();
    private final List<Station> order = new ArrayList<>();

    /** @param topics their ids in order, each with a name and an icon; may be null */
    Course(ConfigurationSection topics, List<Station> all, Logger logger) {
        this.all = all;
        for (String id : topics == null ? Set.<String>of() : topics.getKeys(false)) {
            List<Station> stations = all.stream().filter(station -> station.lesson().topic().equals(id)).toList();
            ConfigurationSection topic = topics.getConfigurationSection(id);
            if (topic == null || stations.isEmpty()) continue;
            this.topics.add(new Topic(topic.getString("name", id), Icon.read(topic, Material.BOOK), stations));
            order.addAll(stations);
        }
        for (Station station : all) {
            if (!station.lesson().topic().isEmpty() && !order.contains(station))
                logger.warning(TutorialServer.CONFIG + ": station " + station.id() + " has an unknown topic, so the menu leaves it out");
        }
    }

    /** Also the stations without a topic. */
    List<Station> all() {
        return all;
    }

    List<Topic> topics() {
        return topics;
    }

    /** Whether the first topic ends here, the way for who is new. */
    boolean endsRoute(Station station) {
        return !topics.isEmpty() && topics.getFirst().stations().getLast().equals(station);
    }

    /** The next station of the same topic, or null at its end. */
    Station next(Station station) {
        for (Topic topic : topics) {
            int at = topic.stations().indexOf(station);
            if (at >= 0) return at + 1 < topic.stations().size() ? topic.stations().get(at + 1) : null;
        }
        return null;
    }

    /** Where to go on: the first station that is new, counted from the one visited last. Null when none is left. */
    Station resume(List<String> visited) {
        int last = visited.isEmpty() ? -1 : order.stream().map(Station::id).toList().indexOf(visited.getLast());
        for (int step = 1; step <= order.size(); step++) {
            Station next = order.get((last + step) % order.size());
            if (!visited.contains(next.id())) return next;
        }
        return null;
    }

    /** The stations that fit these words best. One when it is clear, none when nothing fits. */
    List<Station> find(String words) {
        String asked = words.strip();
        for (Station station : all) {
            if (station.name().equalsIgnoreCase(asked) || station.id().equalsIgnoreCase(asked)
                    || station.lesson().warp().equalsIgnoreCase(asked) && !asked.isEmpty()) return List.of(station);
        }
        List<Station> found = new ArrayList<>();
        int best = 1;
        for (Station station : all) {
            Set<String> known = words(station);
            int fits = split(asked).mapToInt(word -> fits(word, known)).sum();
            if (fits < best) continue;
            if (fits > best) found.clear();
            best = fits;
            found.add(station);
        }
        return found;
    }

    /** What to offer while somebody types. */
    Set<String> suggest(String typed) {
        Set<String> words = new TreeSet<>();
        for (Station station : all) {
            words.add(station.name().toLowerCase(Locale.ROOT));
            if (!typed.isBlank()) station.lesson().search().forEach(word -> words.add(word.toLowerCase(Locale.ROOT)));
        }
        words.removeIf(word -> !word.startsWith(typed.toLowerCase(Locale.ROOT)));
        return words;
    }

    private static int fits(String word, Set<String> known) {
        if (known.contains(word)) return 3;
        return word.length() >= PART && known.stream().anyMatch(one -> one.length() >= PART && (one.startsWith(word) || word.startsWith(one))) ? 1 : 0;
    }

    private static Set<String> words(Station station) {
        Set<String> words = new HashSet<>();
        split(station.name()).forEach(words::add);
        split(station.id()).forEach(words::add);
        station.lesson().search().stream().flatMap(Course::split).forEach(words::add);
        words.remove("and");
        return words;
    }

    private static Stream<String> split(String text) {
        return Stream.of(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")).filter(word -> !word.isEmpty());
    }
}
