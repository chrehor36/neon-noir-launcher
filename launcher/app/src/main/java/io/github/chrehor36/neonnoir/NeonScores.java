package io.github.chrehor36.neonnoir;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Your teams' games (SCORES_TEAMS) and your players' matches (SCORES_PLAYERS) from ESPN's public scoreboard feed
 * (unofficial, no account): live, last and next, with where each one airs. NeonSports turns them into More's panels.
 */
final class NeonScores {
    static final class Side {
        final String abbr, name, score;
        final List<String> lines;
        /** A tennis player's ranking or a college team's AP rank (0 when unranked), and full name (SCORES_PLAYERS). */
        int rank;
        String fullName = "";
        /** Won the finished game or match. */
        boolean winner;
        /** The season record, "6-2" (team sports; may be empty). */
        String record = "";

        Side(String abbr, String name, String score, List<String> lines) {
            this.abbr = abbr;
            this.name = name;
            this.score = score;
            this.lines = lines;
        }
    }

    static final class Game {
        final String id, state, detail;
        final long startMs;
        final Side away, home;
        String leaders = "";
        /** Where it airs, as ESPN names it: "Fox", "ESPN", "Netflix" (empty until announced). See NeonWhere. */
        final List<String> networks = new ArrayList<>();
        boolean tennis;
        /** A tennis match's round ("Quarterfinal") and tournament ("Paris Masters"). */
        String round = "", event = "";
        /** A Grand Slam, a Masters or the tour's Finals. */
        boolean big;

        Game(String id, String state, String detail, long startMs, Side away, Side home) {
            this.id = id;
            this.state = state;
            this.detail = detail;
            this.startMs = startMs;
            this.away = away;
            this.home = home;
        }

        boolean live() {
            return "in".equals(state);
        }

        boolean done() {
            return "post".equals(state);
        }
    }

    /** One team's picture: any of the three may be null. */
    static final class Team {
        final String key;
        Game live, last, next;
        /** "Celtics", "Boston Celtics", "3-5", "4th in Atlantic Division" (any may be empty). */
        String name = "", fullName = "", record = "", standing = "", id = "";
        /** The division's name and its teams in order, as {name, record, "me" for this team}. */
        String division = "";
        final List<String[]> table = new ArrayList<>();

        Team(String key) {
            this.key = key;
        }

        /**
         * In season: a game live, or one within 10 days either side. Ten days covers an NFL bye week and
         * baseball's All-Star break; the months between seasons don't qualify.
         */
        boolean inSeason(long now) {
            long window = 10L * 24 * 3600_000L;
            return live != null || (last != null && now - last.startMs < window)
                    || (next != null && next.startMs - now < window);
        }
    }

    private NeonScores() {
    }

    /** Background thread. Empty when no teams are set or nothing could be read. */
    static List<Team> load(Context ctx) {
        List<Team> out = new ArrayList<>();
        for (String key : NeonConfig.teams()) {
            Team t = team(ctx, key);
            if (t != null) out.add(t);
        }
        return out;
    }

    // ---- Players: SCORES_PLAYERS (tennis) ------------------------------------------------------------------

    /** A followed player: their matches, ranking, and the tour's next big tournament. */
    static final class Player {
        final String key;
        /** "N. Djokovic", "Novak Djokovic". */
        String name = "", fullName = "";
        int rank;
        Game live, next, last;
        String bigEvent = "";
        long bigEventMs;
        /** The tour's top four, as {"A. Zverev", "10,350", "me" for this player}. */
        final List<String[]> top = new ArrayList<>();

        Player(String key) {
            this.key = key;
            fullName = name = key.substring(key.lastIndexOf('/') + 1);
        }

        private boolean is(Side s) {
            return s.fullName.toLowerCase(Locale.ROOT).contains(key.substring(key.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT));
        }

        /** This player's side of a match. */
        Side mine(Game g) {
            return is(g.home) ? g.home : g.away;
        }

        Side opponent(Game g) {
            return is(g.home) ? g.away : g.home;
        }
    }

    private static final long DAY = 24 * 3600_000L;
    /** How far back to look for a player's last match, in steps, and how far ahead for the next big tournament. */
    private static final int BACK_STEP = 15, BACK_STEPS = 5, AHEAD = 45;

    /** The followed tennis players, with their matches (this week's, else the latest). Background thread. */
    static List<Player> players(Context ctx) {
        List<Player> all = new ArrayList<>();
        List<String> tours = new ArrayList<>();
        for (String key : NeonConfig.players()) {
            if (!key.startsWith("tennis/")) continue;
            all.add(new Player(key));
            String tour = key.substring(0, key.lastIndexOf('/'));
            if (!tours.contains(tour)) tours.add(tour);
        }
        long now = System.currentTimeMillis();
        for (String tour : tours) {
            List<Player> players = new ArrayList<>();
            for (Player p : all) if (p.key.startsWith(tour + "/")) players.add(p);
            scan(tennisEvents(ctx, tour), players, now);
            JSONArray ahead = tennisEvents(ctx, tour, now, now + AHEAD * DAY, 3 * 3600_000L);
            scan(ahead, players, now);
            bigEvent(ahead, players, now);
            // Between tournaments, the last match is a few weeks back.
            for (int i = 0; i < BACK_STEPS; i++) {
                boolean found = true;
                for (Player p : players) found &= p.last != null;
                if (found) break;
                scan(tennisEvents(ctx, tour, now - (long) BACK_STEP * (i + 1) * DAY, now - (long) BACK_STEP * i * DAY, 12 * 3600_000L),
                        players, now);
            }
            rankings(ctx, tour, players);
        }
        return all;
    }

    /** Files each followed player's matches under live, next and last. */
    private static void scan(JSONArray events, List<Player> players, long now) {
        for (int i = 0; events != null && i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            JSONArray groupings = ev == null ? null : ev.optJSONArray("groupings");
            for (int k = 0; groupings != null && k < groupings.length(); k++) {
                JSONArray comps = groupings.optJSONObject(k) == null ? null : groupings.optJSONObject(k).optJSONArray("competitions");
                for (int c = 0; comps != null && c < comps.length(); c++) {
                    Game g = comps.optJSONObject(c) == null ? null : tennisGame(comps.optJSONObject(c), tournamentName(ev.optString("name", "")));
                    if (g == null) continue;
                    g.big = isBig(ev.optString("name", ""), ev.optBoolean("major"));
                    for (Player p : players) {
                        if (!p.is(g.away) && !p.is(g.home)) continue;
                        p.name = p.mine(g).name;
                        p.fullName = p.mine(g).fullName;
                        if (g.live()) p.live = g;
                        else if (g.done()) {
                            if (p.last == null || g.startMs > p.last.startMs) p.last = g;
                        } else if (g.startMs > now - DAY / 2 && (p.next == null || g.startMs < p.next.startMs)) p.next = g;
                    }
                }
            }
        }
    }

    /** The next Grand Slam, Masters or Finals to start. */
    private static void bigEvent(JSONArray events, List<Player> players, long now) {
        String name = "";
        long at = Long.MAX_VALUE;
        for (int i = 0; events != null && i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev == null || !isBig(ev.optString("name", ""), ev.optBoolean("major"))) continue;
            long start = parseTime(ev.optString("date", ""));
            if (start > now && start < at) {
                at = start;
                name = tournamentName(ev.optString("name", ""));
            }
        }
        if (name.isEmpty()) return;
        for (Player p : players) {
            p.bigEvent = name;
            p.bigEventMs = at;
        }
    }

    static boolean isBig(String event, boolean major) {
        return major || event.matches(".*(Masters|Finals|1000).*") && !event.contains("Next Gen");
    }

    private static void rankings(Context ctx, String tour, List<Player> players) {
        String body = NeonNet.text(ctx, "https://site.api.espn.com/apis/site/v2/sports/" + tour + "/rankings", null, DAY);
        if (body == null) return;
        try {
            JSONArray ranks = new JSONObject(body).getJSONArray("rankings").getJSONObject(0).getJSONArray("ranks");
            for (int i = 0; i < ranks.length(); i++) {
                JSONObject r = ranks.getJSONObject(i), a = r.optJSONObject("athlete");
                if (a == null) continue;
                Side s = new Side("", a.optString("shortName", a.optString("displayName", "")), "", new ArrayList<>());
                s.fullName = a.optString("displayName", "");
                for (Player p : players) {
                    boolean me = p.is(s);
                    if (me && p.rank == 0) {
                        p.rank = r.optInt("current", 0);
                        p.fullName = s.fullName;
                    }
                    if (i < 4) p.top.add(new String[]{s.name, String.format(Locale.US, "%,d", Math.round(r.optDouble("points", 0))), me ? "me" : ""});
                }
            }
        } catch (Exception ignored) {
            // No rankings: the names show without them.
        }
    }

    /** The followed players' matches (SCORES_PLAYERS): each one's live match, else next, else latest. */
    static List<Game> playerMatches(Context ctx) {
        List<Game> out = new ArrayList<>();
        for (String key : NeonConfig.players()) {
            Game g = playerMatch(ctx, key);
            if (g != null) out.add(g);
        }
        return out;
    }

    /** This week's events on the tour (tennis/atp), or null. */
    private static JSONArray tennisEvents(Context ctx, String tour) {
        return tennisEvents(ctx, tour, "", 60_000L);
    }

    /** The events between two dates, or null. */
    private static JSONArray tennisEvents(Context ctx, String tour, long from, long to, long maxAge) {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.systemDefault());
        return tennisEvents(ctx, tour, "?dates=" + f.format(Instant.ofEpochMilli(from)) + "-" + f.format(Instant.ofEpochMilli(to)), maxAge);
    }

    private static JSONArray tennisEvents(Context ctx, String tour, String query, long maxAge) {
        String body = NeonNet.text(ctx, "https://site.api.espn.com/apis/site/v2/sports/" + tour + "/scoreboard" + query, null, maxAge);
        if (body == null) return null;
        try {
            return new JSONObject(body).optJSONArray("events");
        } catch (Exception e) {
            return null;
        }
    }

    /** A tennis match from ESPN's competition, with set scores and rankings; null for a TBD pairing. */
    private static Game tennisGame(JSONObject comp, String tournament) {
        try {
            JSONArray cs = comp.optJSONArray("competitors");
            if (cs == null || cs.length() != 2) return null;
            Side[] sides = new Side[2];
            for (int s = 0; s < 2; s++) {
                JSONObject c = cs.getJSONObject(s);
                JSONObject a = c.optJSONObject("athlete");
                String full = a == null ? "" : a.optString("displayName", "");
                if (full.isEmpty() || full.equals("TBD")) return null;
                List<String> sets = new ArrayList<>();
                JSONArray ls = c.optJSONArray("linescores");
                for (int x = 0; ls != null && x < ls.length(); x++) sets.add(String.valueOf((int) ls.getJSONObject(x).optDouble("value", 0)));
                String shortName = a.optString("shortName", full);
                sides[s] = new Side(shortName, shortName, String.join("   ", sets), sets);
                JSONObject rank = c.optJSONObject("curatedRank");
                sides[s].rank = rank == null ? 0 : rank.optInt("current", 0);
                sides[s].fullName = full;
                sides[s].winner = c.optBoolean("winner", false);
            }
            JSONObject type = comp.getJSONObject("status").getJSONObject("type");
            Game g = new Game(comp.optString("id"), type.optString("state", "pre"), type.optString("shortDetail", ""),
                    parseTime(comp.optString("date", "")), sides[0], sides[1]);
            g.tennis = true;
            JSONObject round = comp.optJSONObject("round");
            g.round = round == null ? "" : round.optString("displayName", "");
            g.event = tournament;
            networks(comp, g.networks);
            return g;
        } catch (Exception e) {
            return null;
        }
    }

    /** "Rolex Paris Masters" -> "Paris Masters", "Brisbane International presented by ANZ" -> "Brisbane International". */
    static String tournamentName(String full) {
        return full.replaceFirst("^(Rolex|Nitto) ", "").replaceFirst(" presented by .*$", "");
    }

    /**
     * Where a game airs, in ESPN's order. The scoreboard lists names ({"names": ["ESPN", "ABC"]}), a team's schedule
     * one entry per network ({"media": {"shortName": "Fox"}}).
     */
    private static void networks(JSONObject comp, List<String> out) {
        JSONArray bs = comp.optJSONArray("broadcasts");
        for (int i = 0; bs != null && i < bs.length(); i++) {
            JSONObject b = bs.optJSONObject(i);
            if (b == null) continue;
            JSONArray names = b.optJSONArray("names");
            for (int k = 0; names != null && k < names.length(); k++) add(out, names.optString(k, ""));
            JSONObject media = b.optJSONObject("media");
            if (media != null) add(out, media.optString("shortName", ""));
        }
    }

    private static void add(List<String> out, String name) {
        if (!name.isEmpty() && !out.contains(name)) out.add(name);
    }

    /** The player's live match, else their next, else their latest, in this week's tournament(s). */
    private static Game playerMatch(Context ctx, String key) {
        String[] p = key.split("/");
        JSONArray events = tennisEvents(ctx, p[0] + "/" + p[1]);
        if (events == null) return null;
        String who = p[2].toLowerCase(Locale.ROOT);
        Game live = null, next = null, last = null;
        try {
            for (int i = 0; i < events.length(); i++) {
                JSONObject ev = events.getJSONObject(i);
                JSONArray groupings = ev.optJSONArray("groupings");
                for (int k = 0; groupings != null && k < groupings.length(); k++) {
                    JSONArray comps = groupings.getJSONObject(k).optJSONArray("competitions");
                    for (int c = 0; comps != null && c < comps.length(); c++) {
                        Game g = tennisGame(comps.getJSONObject(c), tournamentName(ev.optString("name", "")));
                        if (g == null || !(g.away.fullName.toLowerCase(Locale.ROOT).contains(who)
                                || g.home.fullName.toLowerCase(Locale.ROOT).contains(who))) continue;
                        if (g.live()) live = g;
                        else if (g.done()) { if (last == null || g.startMs > last.startMs) last = g; }
                        else if (next == null || g.startMs < next.startMs) next = g;
                    }
                }
            }
        } catch (Exception e) {
            return null;
        }
        return live != null ? live : next != null ? next : last;
    }

    /**
     * The team to feature: one with a live game; else the first in SCORES_TEAMS order that's in season (so the
     * Bears in the fall, the Braves or Cubs in the summer); else, between seasons, the one whose next game comes
     * soonest; else the first.
     */
    static Team featured(List<Team> teams) {
        return featured(teams, System.currentTimeMillis());
    }

    static Team featured(List<Team> teams, long now) {
        if (teams == null || teams.isEmpty()) return null;
        for (Team t : teams) if (t.live != null) return t;
        for (Team t : teams) if (t.inSeason(now)) return t;
        Team soonest = null;
        for (Team t : teams) {
            if (t.next != null && (soonest == null || t.next.startMs < soonest.next.startMs)) soonest = t;
        }
        return soonest != null ? soonest : teams.get(0);
    }

    private static Team team(Context ctx, String key) {
        String[] p = key.split("/");
        String base = "https://site.api.espn.com/apis/site/v2/sports/" + p[0] + "/" + p[1];
        Team t = new Team(key);
        try {
            String body = NeonNet.text(ctx, base + "/teams/" + p[2], null, 60_000L);
            if (body != null) {
                JSONObject team = new JSONObject(body).getJSONObject("team");
                t.id = team.optString("id", "");
                t.name = team.optString("shortDisplayName", team.optString("name", ""));
                t.fullName = team.optString("displayName", t.name);
                t.standing = team.optString("standingSummary", "");
                JSONObject rec = team.optJSONObject("record");
                JSONArray items = rec == null ? null : rec.optJSONArray("items");
                if (items != null && items.length() > 0) t.record = items.getJSONObject(0).optString("summary", "");
                JSONArray next = team.optJSONArray("nextEvent");
                if (next != null && next.length() > 0) {
                    Game g = game(next.getJSONObject(0));
                    if (g != null && g.live()) t.live = g;
                    else if (g != null && !g.done()) t.next = g;
                }
            }
            String sched = NeonNet.text(ctx, base + "/teams/" + p[2] + "/schedule", null, 10 * 60_000L);
            if (sched != null) {
                JSONArray events = new JSONObject(sched).optJSONArray("events");
                long now = System.currentTimeMillis();
                for (int i = 0; events != null && i < events.length(); i++) {
                    Game g = game(events.getJSONObject(i));
                    if (g == null) continue;
                    if (g.done() && (t.last == null || g.startMs > t.last.startMs)) t.last = g;
                    if (!g.done() && !g.live() && g.startMs > now && (t.next == null || g.startMs < t.next.startMs)
                            && (t.live == null || !g.id.equals(t.live.id))) {
                        t.next = g;
                    }
                }
            }
            // Line scores, leaders and the division for the panel: the live game, or else the last final.
            Game box = t.live != null ? t.live : t.last;
            if (box != null) summary(ctx, base, t, box, t.live != null ? 30_000L : 3600_000L);
        } catch (Exception e) {
            // Keep whatever was read.
        }
        return t.live == null && t.last == null && t.next == null ? null : t;
    }

    private static void summary(Context ctx, String base, Team t, Game g, long maxAge) {
        String body = NeonNet.text(ctx, base + "/summary?event=" + g.id, null, maxAge);
        if (body == null) return;
        try {
            JSONObject j = new JSONObject(body);
            JSONArray comps = j.getJSONObject("header").getJSONArray("competitions").getJSONObject(0).getJSONArray("competitors");
            for (int i = 0; i < comps.length(); i++) {
                JSONObject c = comps.getJSONObject(i);
                String abbr = c.getJSONObject("team").optString("abbreviation");
                List<String> lines = new ArrayList<>();
                JSONArray ls = c.optJSONArray("linescores");
                for (int k = 0; ls != null && k < ls.length(); k++) lines.add(ls.getJSONObject(k).optString("displayValue", "–"));
                Side s = abbr.equals(g.away.abbr) ? g.away : abbr.equals(g.home.abbr) ? g.home : null;
                if (s != null) {
                    s.lines.clear();
                    s.lines.addAll(lines);
                }
            }
            standings(j, t);
            // Your team's top two (in football the passer and the rusher).
            JSONArray leaders = j.optJSONArray("leaders");
            List<String> parts = new ArrayList<>();
            for (int i = 0; leaders != null && i < leaders.length(); i++) {
                JSONObject side = leaders.getJSONObject(i).optJSONObject("team");
                if (side == null || !side.optString("id", "").equals(t.id)) continue;
                JSONArray cats = leaders.getJSONObject(i).optJSONArray("leaders");
                for (int k = 0; cats != null && k < cats.length() && parts.size() < 2; k++) {
                    JSONObject cat = cats.getJSONObject(k);
                    JSONArray who = cat.optJSONArray("leaders");
                    if (who == null || who.length() == 0) continue;
                    JSONObject top = who.getJSONObject(0), athlete = top.optJSONObject("athlete");
                    String name = athlete == null ? "" : athlete.optString("shortName", athlete.optString("displayName", ""));
                    if (name.isEmpty()) continue;
                    String value = top.optString("displayValue", "");
                    // Football values already say what they are ("17/34, 188 YDS, 2 TD"); bare numbers get a label.
                    String label = value.matches("[\\d.]+") ? " " + abbreviate(cat.optString("name", "")) : "";
                    parts.add((name + " " + stats(value) + label).trim());
                }
            }
            g.leaders = String.join(" · ", parts).trim();
        } catch (Exception ignored) {
            // No box score: the panel shows the totals only.
        }
    }

    /** "17/28, 120 YDS, 1 TD" -> "120 yds, 1 TD"; "19 CAR, 63 YDS, 2 TD" -> "63 yds, 2 TD". */
    static String stats(String value) {
        return value.replaceFirst("^(\\d+/\\d+|\\d+ CAR), ", "").replace("YDS", "yds");
    }

    /** The team's division from the game's page: its name, order and records. */
    private static void standings(JSONObject summary, Team t) {
        JSONObject st = summary.optJSONObject("standings");
        JSONArray groups = st == null ? null : st.optJSONArray("groups");
        for (int i = 0; groups != null && i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i), table = group == null ? null : group.optJSONObject("standings");
            JSONArray entries = table == null ? null : table.optJSONArray("entries");
            List<String[]> rows = new ArrayList<>();
            int at = -1;
            for (int k = 0; entries != null && k < entries.length(); k++) {
                JSONObject e = entries.optJSONObject(k);
                if (e == null) continue;
                String wins = "", losses = "", overall = "";
                JSONArray stats = e.optJSONArray("stats");
                for (int n = 0; stats != null && n < stats.length(); n++) {
                    JSONObject x = stats.optJSONObject(n);
                    if (x == null) continue;
                    String v = x.optString("displayValue", "");
                    if (x.optString("name").equals("wins")) wins = v;
                    if (x.optString("name").equals("losses")) losses = v;
                    if (x.optString("name").equals("overall")) overall = v;
                }
                boolean me = e.optString("id", "").equals(t.id);
                if (me) at = rows.size();
                rows.add(new String[]{me && !t.name.isEmpty() ? t.name : nickname(e.optString("team", ""), e.optString("link", "")),
                        overall.isEmpty() ? wins + "-" + losses : overall, me ? "me" : ""});
            }
            if (at < 0) continue;
            t.division = group.optString("divisionHeader", "");
            t.table.clear();
            t.table.addAll(rows);
            if (t.standing.isEmpty() && !t.division.isEmpty()) t.standing = ordinal(at + 1) + " in " + t.division;
            return;
        }
    }

    /** The standings name only the city: "Green Bay" with ".../gb/green-bay-packers" is the "Packers". */
    static String nickname(String city, String link) {
        String slug = link.substring(link.lastIndexOf('/') + 1), place = city.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        if (place.isEmpty() || !slug.startsWith(place + "-")) return city;
        StringBuilder out = new StringBuilder();
        for (String w : slug.substring(place.length() + 1).split("-")) {
            if (w.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return out.length() == 0 ? city : out.toString();
    }

    static String ordinal(int n) {
        String end = n % 100 >= 11 && n % 100 <= 13 ? "th" : n % 10 == 1 ? "st" : n % 10 == 2 ? "nd" : n % 10 == 3 ? "rd" : "th";
        return n + end;
    }

    private static String abbreviate(String stat) {
        switch (stat) {
            case "points": return "PTS";
            case "rebounds": return "REB";
            case "assists": return "AST";
            case "passingYards": return "PASS YDS";
            case "rushingYards": return "RUSH YDS";
            case "receivingYards": return "REC YDS";
            case "goals": return "G";
            default: return "";
        }
    }

    private static Game game(JSONObject event) {
        try {
            JSONObject comp = event.getJSONArray("competitions").getJSONObject(0);
            JSONObject type = comp.getJSONObject("status").getJSONObject("type");
            Side away = null, home = null;
            JSONArray cs = comp.getJSONArray("competitors");
            for (int i = 0; i < cs.length(); i++) {
                JSONObject c = cs.getJSONObject(i);
                JSONObject team = c.getJSONObject("team");
                Object sc = c.opt("score");
                String score = sc instanceof JSONObject ? ((JSONObject) sc).optString("displayValue", "")
                        : sc == null || sc == JSONObject.NULL ? "" : String.valueOf(sc);
                Side s = new Side(team.optString("abbreviation", "?"), team.optString("shortDisplayName", team.optString("name", "")),
                        score, new ArrayList<>());
                s.winner = c.optBoolean("winner", false);
                JSONArray recs = c.optJSONArray("records");
                if (recs == null) recs = c.optJSONArray("record");
                if (recs != null && recs.length() > 0) {
                    JSONObject r = recs.getJSONObject(0);
                    s.record = r.optString("summary", r.optString("displayValue", ""));
                }
                // College polls: 1-25 is ranked, ESPN's 99 means unranked.
                JSONObject cr = c.optJSONObject("curatedRank");
                int rank = cr == null ? 0 : cr.optInt("current", 0);
                s.rank = rank >= 1 && rank <= 25 ? rank : 0;
                if ("home".equals(c.optString("homeAway"))) home = s;
                else away = s;
            }
            if (away == null || home == null) return null;
            Game g = new Game(event.optString("id"), type.optString("state", "pre"), type.optString("shortDetail", ""),
                    parseTime(event.optString("date", comp.optString("date", ""))), away, home);
            networks(comp, g.networks);
            if (g.done() && !away.winner && !home.winner) {
                try {
                    int a = Integer.parseInt(away.score.trim()), h = Integer.parseInt(home.score.trim());
                    away.winner = a > h;
                    home.winner = h > a;
                } catch (NumberFormatException ignored) {
                    // No scores: nobody marked.
                }
            }
            return g;
        } catch (Exception e) {
            return null;
        }
    }

    private static long parseTime(String s) {
        try {
            return OffsetDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm[:ss]X")).toInstant().toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * "Tonight · 7:30 PM", "Tomorrow · …", "Yesterday · …", "Thu · 7:30 PM" in the coming week, "Last Thu · …" in
     * the past one, else "Nov 12 · 7:30 PM".
     * ESPN puts a not-yet-announced start (spring training, playoffs) at midnight: that shows the date alone.
     */
    static String when(long ms) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault());
        LocalDate today = LocalDate.now(), day = t.toLocalDate();
        boolean timeKnown = t.getHour() != 0 || t.getMinute() != 0;
        String time = timeKnown ? " · " + t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)) : "";
        if (day.equals(today)) return "Tonight" + time;
        if (day.equals(today.plusDays(1))) return "Tomorrow" + time;
        if (day.equals(today.minusDays(1))) return "Yesterday" + time;
        // Last Monday's final and next Monday's game mustn't both say "Mon".
        if (day.isAfter(today.minusDays(7)) && day.isBefore(today)) {
            return "Last " + t.format(DateTimeFormatter.ofPattern("EEE", Locale.US)) + time;
        }
        if (day.isAfter(today) && day.isBefore(today.plusDays(7))) {
            return t.format(DateTimeFormatter.ofPattern("EEE", Locale.US)) + time;
        }
        return t.format(DateTimeFormatter.ofPattern("MMM d", Locale.US)) + time;
    }

    /** "6-7 7-6 6-1" from the first side's view. */
    static String sets(Game g) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < Math.min(g.away.lines.size(), g.home.lines.size()); i++) {
            parts.add(g.away.lines.get(i) + "-" + g.home.lines.get(i));
        }
        return String.join(" ", parts);
    }

    /** Chip line for a tennis match: "N. Djokovic v V. Vacherot · 6-7 7-6 6-1". */
    static String chipLine(Game g) {
        String s = sets(g);
        String names = g.away.name + " v " + g.home.name;
        if (g.live()) return names + " · " + (s.isEmpty() ? "Live" : s);
        if (g.done()) return names + " · Final " + s;
        return names + " · " + when(g.startMs);
    }

    /** One line for the Home chip, or null when there is nothing worth showing. */
    static String chipLine(Team t) {
        if (t == null) return null;
        // Written from your team's side, with full names: "Bears 21 – 14 Buccaneers", "Bears at Packers".
        String mine = t.key.substring(t.key.lastIndexOf('/') + 1).toUpperCase(Locale.ROOT);
        if (t.live != null) return scoreLine(t.live, mine) + " · " + t.live.detail;
        long now = System.currentTimeMillis();
        if (t.last != null && now - t.last.startMs < 20 * 3600_000L) return scoreLine(t.last, mine) + " · Final";
        if (t.next != null) {
            Game g = t.next;
            boolean home = g.home.abbr.equalsIgnoreCase(mine);
            Side us = home ? g.home : g.away, them = home ? g.away : g.home;
            return us.name + (home ? " vs " : " at ") + them.name + " · " + when(g.startMs);
        }
        return null;
    }

    private static String scoreLine(Game g, String mine) {
        boolean home = g.home.abbr.equalsIgnoreCase(mine);
        Side us = home ? g.home : g.away, them = home ? g.away : g.home;
        return us.name + " " + us.score + " – " + them.score + " " + them.name;
    }
}
