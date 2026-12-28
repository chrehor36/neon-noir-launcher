package io.github.chrehor36.neonnoir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

import org.junit.Test;

public class NeonSportsTest {
    private static final ZoneId NY = ZoneId.of("America/New_York");
    /** Monday, December 28, 2026, 11 AM Eastern. */
    private static final long NOW = Instant.parse("2026-12-28T16:00:00Z").toEpochMilli();
    private static final String YTTV = "com.google.android.youtube.tvunplugged", PEACOCK = "com.peacocktv.peacockandroid";
    private static final Predicate<String> TV = p -> p.equals(YTTV) || p.equals(PEACOCK) || p.equals("com.amazon.amazonvideo.livingroom");

    private static long at(String iso) {
        return Instant.parse(iso).toEpochMilli();
    }

    private static NeonScores.Side side(String abbr, String name, String score, boolean won, String... lines) {
        NeonScores.Side s = new NeonScores.Side(abbr, name, score, new ArrayList<>(Arrays.asList(lines)));
        s.fullName = name;
        s.winner = won;
        return s;
    }

    private static NeonScores.Game game(String state, String detail, String start, NeonScores.Side away, NeonScores.Side home, String... nets) {
        NeonScores.Game g = new NeonScores.Game(start, state, detail, at(start), away, home);
        g.networks.addAll(Arrays.asList(nets));
        return g;
    }

    private static NeonScores.Team bears() {
        NeonScores.Team t = new NeonScores.Team("football/nfl/chi");
        t.name = "Bears";
        t.fullName = "Chicago Bears";
        t.record = "12-3";
        t.standing = "1st in NFC North";
        t.next = game("pre", "", "2027-01-03T21:25:00Z", side("DET", "Lions", "", false), side("CHI", "Bears", "", false), "Fox");
        t.last = game("post", "Final", "2026-12-25T18:00:00Z", side("GB", "Packers", "19", false, "0", "10", "0", "9"),
                side("CHI", "Bears", "21", true, "7", "0", "7", "7"), "Netflix");
        return t;
    }

    private static NeonScores.Player player(String name) {
        NeonScores.Player p = new NeonScores.Player("tennis/atp/" + name);
        p.bigEvent = "Australian Open";
        p.bigEventMs = at("2027-01-17T05:00:00Z");
        return p;
    }

    private static NeonScores.Game match(String state, String start) {
        NeonScores.Game g = game(state, "", start, side("", "B. Shelton", "", false, "4", "2"), side("", "N. Djokovic", "", false, "6", "3"), "ESPN2");
        g.tennis = true;
        g.big = true;
        g.round = "Quarterfinal";
        return g;
    }

    private static NeonSports.Board board(List<NeonScores.Team> teams, List<NeonScores.Player> players, long now) {
        return NeonSports.board(teams, players, now, NY, TV);
    }

    @Test public void bearsLeadWithWhereToWatch() {
        NeonSports.Board b = board(Arrays.asList(bears()), Arrays.asList(player("Djokovic"), player("Alcaraz")), NOW);
        assertEquals("Chicago Bears", b.main.title);
        assertEquals("12-3 · 1st in NFC North", b.main.badge);
        assertEquals("Lions at Bears", b.main.headline);
        assertEquals("Sunday · 4:25 PM", b.main.when);
        assertEquals("YouTube TV · Fox", b.main.where.line());
        assertEquals("Friday · Final", b.main.boxTitle);
        assertEquals("Beat Packers 21-19", b.main.result);
        assertEquals(2, b.side.size());
        assertEquals("Australian Open", b.side.get(0).headline);
        assertEquals("Jan 17", b.side.get(0).when);
        assertFalse(b.side.get(0).game);
        assertNull(b.side.get(0).where);
    }

    @Test public void liveMatchTakesTheBigPanelButNotFromALiveGame() {
        NeonScores.Player novak = player("Djokovic");
        novak.live = match("in", "2026-12-28T15:00:00Z");
        NeonScores.Team t = bears();
        NeonSports.Board b = board(Arrays.asList(t), Arrays.asList(novak, player("Alcaraz")), NOW);
        assertEquals("Djokovic v Shelton", b.main.headline);
        assertEquals("Live · Quarterfinal", b.main.when);
        assertEquals("YouTube TV · ESPN2", b.main.where.line());
        assertEquals("Chicago Bears", b.side.get(0).title);
        assertEquals("Alcaraz", b.side.get(1).title);
        t.live = game("in", "4:12 - 3rd", "2026-12-28T15:00:00Z", side("DET", "Lions", "14", false), side("CHI", "Bears", "21", false), "Fox");
        b = board(Arrays.asList(t), Arrays.asList(novak), NOW);
        assertEquals("Bears 21 – 14 Lions", b.main.headline);
        assertEquals("Live · 4:12 - 3rd", b.main.when);
    }

    @Test public void afterTheSeasonTennisThenTheOtherTeams() {
        long june = at("2027-06-28T16:00:00Z");
        NeonScores.Team t = bears(), cubs = new NeonScores.Team("baseball/mlb/chc");
        t.next = null;
        cubs.fullName = "Chicago Cubs";
        cubs.next = game("pre", "", "2027-06-28T18:20:00Z", side("STL", "Cardinals", "", false), side("CHC", "Cubs", "", false), "Marquee");
        NeonScores.Player novak = player("Djokovic");
        NeonSports.Board b = board(Arrays.asList(t, cubs), Arrays.asList(novak), june);
        assertEquals("Chicago Cubs", b.main.title);
        assertEquals("Today · 2:20 PM", b.main.when);
        assertEquals("Marquee", b.main.where.line());
        novak.next = match("pre", "2027-06-29T12:00:00Z");
        b = board(Arrays.asList(t, cubs), Arrays.asList(novak), june);
        assertEquals("Djokovic v Shelton", b.main.headline);
        assertEquals("Tomorrow · 8:00 AM · Quarterfinal", b.main.when);
    }

    @Test public void lastMatchReadsFromThePlayersSide() {
        NeonScores.Player novak = player("Djokovic");
        novak.last = game("post", "Final", "2026-11-04T14:40:00Z", side("", "R. Hijikata", "", true, "2", "6", "6"),
                side("", "N. Djokovic", "", false, "6", "3", "3"));
        novak.last.event = "Paris Masters";
        NeonSports.Spot s = board(new ArrayList<>(), Arrays.asList(novak), NOW).main;
        assertEquals("Lost to Hijikata 6-2 3-6 3-6", s.result);
        assertEquals("Paris Masters · Nov 4", s.resultNote);
        assertEquals("de Minaur", NeonSports.lastName("A. de Minaur"));
    }

    @Test public void nothingFollowedIsNull() {
        assertNull(board(new ArrayList<>(), new ArrayList<>(), NOW));
    }

    @Test public void whereToWatch() {
        assertEquals("YouTube TV · ESPN or ABC", NeonWhere.of(Arrays.asList("ESPN", "ABC"), TV).line());
        assertEquals("YouTube TV · CBS", NeonWhere.of(Arrays.asList("CBS"), TV).line());
        assertEquals("Peacock · NBC", NeonWhere.of(Arrays.asList("NBC"), TV).line());
        assertEquals("YouTube TV · NBC", NeonWhere.of(Arrays.asList("NBC"), YTTV::equals).line());
        assertEquals("Prime Video", NeonWhere.of(Arrays.asList("Prime Video"), TV).line());
        assertEquals("Tennis Channel", NeonWhere.of(Arrays.asList("Tennis Channel"), TV).line());
        NeonWhere netflix = NeonWhere.of(Arrays.asList("Netflix"), TV);
        assertEquals("Netflix", netflix.line());
        assertFalse(netflix.ready);
        assertTrue(NeonWhere.of(Arrays.asList("Netflix", "Fox"), TV).ready);
        assertNull(NeonWhere.of(Collections.emptyList(), TV));
    }

    @Test public void feedNames() {
        assertEquals("Packers", NeonScores.nickname("Green Bay", "https://www.espn.com/nfl/team/_/name/gb/green-bay-packers"));
        assertEquals("White Sox", NeonScores.nickname("Chicago", "https://www.espn.com/mlb/team/_/name/chw/chicago-white-sox"));
        assertEquals("New York", NeonScores.nickname("New York", ""));
        assertEquals("120 yds, 1 TD", NeonScores.stats("17/28, 120 YDS, 1 TD"));
        assertEquals("63 yds, 2 TD", NeonScores.stats("19 CAR, 63 YDS, 2 TD"));
        assertEquals("Paris Masters", NeonScores.tournamentName("Rolex Paris Masters"));
        assertEquals("Brisbane International", NeonScores.tournamentName("Brisbane International presented by ANZ"));
        assertFalse(NeonScores.isBig("Next Gen ATP Finals", false));
        assertTrue(NeonScores.isBig("Nitto ATP Finals", false));
        assertEquals("1st 2nd 3rd 4th 11th", String.join(" ", NeonScores.ordinal(1), NeonScores.ordinal(2), NeonScores.ordinal(3),
                NeonScores.ordinal(4), NeonScores.ordinal(11)));
    }
}
