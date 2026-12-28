package io.github.chrehor36.neonnoir;

import android.content.Context;
import android.content.pm.PackageManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * More's Sports section: one big panel and up to two small ones beside it, from your teams and players (NeonScores).
 * The big one goes to a live game, else a followed player's live match, else your first team in its season, else a
 * player with a match coming up in a big tournament, else whichever other team is in season.
 */
final class NeonSports {
    /** A line of the box score or the standings. */
    static final class Row {
        final String name, value;
        final List<String> cells;
        /** Your side, or the winner: bold. The loser: dim. */
        final boolean strong, dim;

        Row(String name, List<String> cells, String value, boolean strong, boolean dim) {
            this.name = name;
            this.cells = cells;
            this.value = value;
            this.strong = strong;
            this.dim = dim;
        }
    }

    /** One team or player, with the words for both sizes of panel. */
    static final class Spot {
        /** "Chicago Bears" and "12-3 · 1st in NFC North" ("12-3" when small). */
        String title = "", badge = "", smallBadge = "";
        /** "Lions at Bears", "Sunday · 4:25 PM", and where it airs (null when not announced). */
        String headline = "", when = "";
        NeonWhere where;
        boolean live;
        /** Small panel: the last result and where it was, shown when no game is set. */
        String result = "", resultNote = "";
        String boxTitle = "", boxNote = "", listTitle = "";
        final List<Row> box = new ArrayList<>(), list = new ArrayList<>();
        /** A match or game is live or scheduled (else the headline is only the next big tournament). */
        boolean game;
    }

    static final class Board {
        Spot main;
        final List<Spot> side = new ArrayList<>();
    }

    private NeonSports() {
    }

    /** Background thread. Null when nothing could be read. */
    static Board load(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Predicate<String> installed = pkg -> pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null;
        return board(NeonScores.load(ctx), NeonScores.players(ctx), System.currentTimeMillis(), ZoneId.systemDefault(), installed);
    }

    static Board board(List<NeonScores.Team> teams, List<NeonScores.Player> players, long now, ZoneId zone, Predicate<String> installed) {
        NeonScores.Team team = NeonScores.featured(teams, now);
        NeonScores.Player player = lead(teams, team, players, now);
        Board b = new Board();
        if (player != null) b.main = spot(player, now, zone, installed);
        else if (team != null) b.main = spot(team, now, zone, installed);
        else if (!players.isEmpty()) {
            player = players.get(0);
            b.main = spot(player, now, zone, installed);
        } else return null;
        if (player != null && team != null) b.side.add(spot(team, now, zone, installed));
        for (NeonScores.Player p : players) if (p != player && b.side.size() < 2) b.side.add(spot(p, now, zone, installed));
        for (NeonScores.Team t : teams) {
            if (t != team && t.inSeason(now) && b.side.size() < 2) b.side.add(spot(t, now, zone, installed));
        }
        return b;
    }

    /** The player who takes the big panel from the team, or null. */
    private static NeonScores.Player lead(List<NeonScores.Team> teams, NeonScores.Team team, List<NeonScores.Player> players, long now) {
        if (team != null && team.live != null) return null;
        for (NeonScores.Player p : players) if (p.live != null) return p;
        if (!teams.isEmpty() && teams.get(0).inSeason(now)) return null;
        for (NeonScores.Player p : players) {
            if (p.next != null && p.next.big && p.next.startMs - now < 3 * 24 * 3600_000L) return p;
        }
        return null;
    }

    private static Spot spot(NeonScores.Team t, long now, ZoneId zone, Predicate<String> installed) {
        Spot s = new Spot();
        s.title = t.fullName.isEmpty() ? t.name : t.fullName;
        s.smallBadge = t.record;
        s.badge = t.standing.isEmpty() ? t.record : t.record.isEmpty() ? t.standing : t.record + " · " + t.standing;
        String mine = t.key.substring(t.key.lastIndexOf('/') + 1).toUpperCase(Locale.ROOT);
        NeonScores.Game g = t.live != null ? t.live : t.next;
        if (g != null) {
            s.game = true;
            s.live = t.live != null;
            s.headline = s.live ? score(g, mine) : g.away.name + " at " + g.home.name;
            s.when = s.live ? "Live" + (g.detail.isEmpty() ? "" : " · " + g.detail) : when(g.startMs, now, zone);
            s.where = NeonWhere.of(g.networks, installed);
        }
        if (t.last != null) {
            boolean home = t.last.home.abbr.equalsIgnoreCase(mine);
            NeonScores.Side us = home ? t.last.home : t.last.away, them = home ? t.last.away : t.last.home;
            s.result = us.winner ? "Beat " + them.name + " " + us.score + "-" + them.score
                    : them.winner ? "Lost to " + them.name + " " + them.score + "-" + us.score
                    : "Tied " + them.name + " " + us.score + "-" + them.score;
            s.resultNote = day(t.last.startMs, now, zone);
            if (g == null) {
                s.headline = score(t.last, mine);
                s.when = "Final · " + s.resultNote;
            }
        }
        NeonScores.Game box = t.live != null ? t.live : t.last;
        if (box != null) {
            s.boxTitle = box == t.live ? "Now" : day(box.startMs, now, zone) + " · Final";
            s.boxNote = box.leaders;
            for (NeonScores.Side side : Arrays.asList(box.away, box.home)) {
                boolean won = box.done() && side.winner, lost = box.done() && !side.winner && (box.away.winner || box.home.winner);
                // Baseball's nine innings don't fit beside the standings: the total alone.
                s.box.add(new Row(side.name, side.lines.size() > 6 ? new ArrayList<>() : side.lines, side.score, won, lost));
            }
        }
        s.listTitle = t.division;
        for (String[] r : t.table) s.list.add(new Row(r[0], new ArrayList<>(), r[1], !r[2].isEmpty(), false));
        return s;
    }

    private static Spot spot(NeonScores.Player p, long now, ZoneId zone, Predicate<String> installed) {
        Spot s = new Spot();
        s.title = p.fullName;
        s.smallBadge = p.rank > 0 ? "#" + p.rank : "";
        s.badge = p.rank > 0 ? "#" + p.rank + " in the world" : "";
        NeonScores.Game g = p.live != null ? p.live : p.next;
        if (g != null) {
            s.game = true;
            s.live = p.live != null;
            s.headline = lastName(p.mine(g).name) + " v " + lastName(p.opponent(g).name);
            s.when = (s.live ? "Live" : when(g.startMs, now, zone)) + (g.round.isEmpty() ? "" : " · " + g.round);
            s.where = NeonWhere.of(g.networks, installed);
        } else if (!p.bigEvent.isEmpty()) {
            s.headline = p.bigEvent;
            // The feed puts a tournament's first day at midnight Eastern.
            s.when = date(p.bigEventMs, ZoneId.of("America/New_York"));
        }
        if (p.last != null) {
            String sets = sets(p, p.last);
            String how = p.last.detail.equals("Walkover") ? ", walkover" : p.last.detail.equals("Retired") ? " " + sets + " (ret.)" : " " + sets;
            s.result = (p.mine(p.last).winner ? "Beat " : "Lost to ") + lastName(p.opponent(p.last).name) + how;
            s.resultNote = p.last.event + " · " + day(p.last.startMs, now, zone);
        }
        NeonScores.Game box = p.live != null ? p.live : p.last;
        if (box != null) {
            s.boxTitle = box == p.live ? box.event : p.last.event + " · " + day(box.startMs, now, zone) + " · " + (box.detail.isEmpty() ? "Final" : box.detail);
            for (NeonScores.Side side : Arrays.asList(box.away, box.home)) {
                boolean won = box.done() && side.winner;
                s.box.add(new Row(side.name, side.lines, "", won, box.done() && !won));
            }
        }
        s.listTitle = p.top.isEmpty() ? "" : "Rankings";
        for (String[] r : p.top) s.list.add(new Row(r[0], new ArrayList<>(), r[1], !r[2].isEmpty(), false));
        return s;
    }

    /** "Bears 21 – 14 Packers", from your team's side. */
    private static String score(NeonScores.Game g, String mine) {
        boolean home = g.home.abbr.equalsIgnoreCase(mine);
        NeonScores.Side us = home ? g.home : g.away, them = home ? g.away : g.home;
        return us.name + " " + us.score + " – " + them.score + " " + them.name;
    }

    /** "6-2 3-6 3-6" from the player's side. */
    private static String sets(NeonScores.Player p, NeonScores.Game g) {
        List<String> us = p.mine(g).lines, them = p.opponent(g).lines, out = new ArrayList<>();
        for (int i = 0; i < Math.min(us.size(), them.size()); i++) out.add(us.get(i) + "-" + them.get(i));
        return String.join(" ", out);
    }

    /** "A. de Minaur" -> "de Minaur". */
    static String lastName(String shortName) {
        return shortName.replaceFirst("^\\S+\\. ", "");
    }

    /** "Today · 1:00 PM", "Tonight · 8:15 PM", "Tomorrow · …", "Sunday · 4:25 PM" this week, else "Jan 17 · …". */
    static String when(long ms, long now, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(zone);
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day = t.toLocalDate();
        // A start that isn't set yet is at midnight in the feed: the day alone.
        boolean known = t.getHour() != 0 || t.getMinute() != 0;
        String d = day.equals(today) ? (t.getHour() >= 17 ? "Tonight" : "Today") : day.equals(today.plusDays(1)) ? "Tomorrow"
                : day.isAfter(today) && day.isBefore(today.plusDays(7)) ? t.format(DateTimeFormatter.ofPattern("EEEE", Locale.US)) : date(ms, zone);
        return known ? d + " · " + t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)) : d;
    }

    /** A past day: "Today", "Yesterday", "Friday" in the last week, else "Nov 22". */
    static String day(long ms, long now, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(zone);
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day = t.toLocalDate();
        if (day.equals(today)) return "Today";
        if (day.equals(today.minusDays(1))) return "Yesterday";
        return day.isAfter(today.minusDays(7)) && day.isBefore(today) ? t.format(DateTimeFormatter.ofPattern("EEEE", Locale.US)) : date(ms, zone);
    }

    private static String date(long ms, ZoneId zone) {
        return Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("MMM d", Locale.US));
    }
}
