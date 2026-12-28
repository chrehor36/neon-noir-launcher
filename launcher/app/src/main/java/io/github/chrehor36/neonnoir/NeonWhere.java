package io.github.chrehor36.neonnoir;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Where to watch a game: the app on this TV that carries the network ESPN lists. "Fox" is "YouTube TV" here, "NBC" is
 * "Peacock", "Netflix" is itself. Being installed is all this can check, not whether there's a subscription.
 */
final class NeonWhere {
    /** The app to open ("YouTube TV"), or the network itself when no known app carries it ("Tennis Channel"). */
    final String service;
    /** The network inside that app ("Fox", "ESPN or ABC"); empty when it has the service's own name. */
    final String network;
    /** False when the service is known but isn't installed (or is switched off) on this TV. */
    final boolean ready;

    private NeonWhere(String service, String network, boolean ready) {
        this.service = service;
        this.network = network;
        this.ready = ready;
    }

    private static final String[][] APPS = {
            {"YouTube TV", "com.google.android.youtube.tvunplugged"},
            {"Peacock", "com.peacocktv.peacockandroid"},
            {"Prime Video", "com.amazon.amazonvideo.livingroom"},
            {"Netflix", "com.netflix.ninja"},
            {"Paramount+", "com.cbs.ott"},
            {"ESPN", "com.espn.gtv"},
            {"Disney+", "com.disney.disneyplus"},
            {"HBO Max", "com.wbd.stream"},
            {"Apple TV", "com.apple.atve.androidtv.appletv"},
            {"YouTube", "com.google.android.youtube.tv"},
    };

    /** The apps that carry a network, best first; empty for one we don't know. */
    private static List<String> carriers(String network) {
        switch (network.toLowerCase(Locale.ROOT)) {
            case "netflix": return Arrays.asList("Netflix");
            case "prime video": case "amazon prime video": return Arrays.asList("Prime Video");
            case "peacock": return Arrays.asList("Peacock");
            case "paramount+": return Arrays.asList("Paramount+");
            case "disney+": return Arrays.asList("Disney+");
            case "hbo max": case "max": return Arrays.asList("HBO Max");
            case "apple tv": case "apple tv+": return Arrays.asList("Apple TV");
            case "youtube": return Arrays.asList("YouTube");
            case "espn+": case "espn unlmtd": case "espn unlimited": return Arrays.asList("ESPN");
            case "nbc": return Arrays.asList("Peacock", "YouTube TV");
            case "cbs": return Arrays.asList("YouTube TV", "Paramount+");
            case "tnt": case "tbs": case "trutv": return Arrays.asList("YouTube TV", "HBO Max");
            case "espn": case "espn2": case "espnu": return Arrays.asList("YouTube TV", "ESPN");
            case "fox": case "fs1": case "fs2": case "abc": case "nfl net": case "nfl network": case "usa net": case "usa":
            case "big ten network": case "btn": case "sec network": case "secn": case "acc network": case "accn":
                return Arrays.asList("YouTube TV");
            default: return new ArrayList<>();
        }
    }

    /** Null when no network has been announced. installed answers for a package name. */
    static NeonWhere of(List<String> networks, Predicate<String> installed) {
        if (networks.isEmpty()) return null;
        // The first network an app on this TV carries.
        for (String n : networks) {
            for (String app : carriers(n)) {
                if (installed.test(pkg(app))) return new NeonWhere(app, inApp(networks, app), true);
            }
        }
        for (String n : networks) {
            List<String> apps = carriers(n);
            if (!apps.isEmpty()) return new NeonWhere(apps.get(0), inApp(networks, apps.get(0)), false);
        }
        return new NeonWhere(networks.get(0), "", true);
    }

    /** The listed networks to look for inside the app: "Fox", "ESPN or ABC". */
    private static String inApp(List<String> networks, String app) {
        List<String> out = new ArrayList<>();
        for (String n : networks) {
            // A streaming service's own name ("Prime Video", "Max") says nothing more about where to look in it.
            boolean own = carriers(n).size() == 1 && !app.equals("YouTube TV");
            if (carriers(n).contains(app) && !own && !n.equalsIgnoreCase(app) && out.size() < 2) out.add(n);
        }
        return String.join(" or ", out);
    }

    private static String pkg(String app) {
        for (String[] a : APPS) if (a[0].equals(app)) return a[1];
        return "";
    }

    /** "YouTube TV · Fox", "Netflix". */
    String line() {
        return network.isEmpty() ? service : service + " · " + network;
    }
}
