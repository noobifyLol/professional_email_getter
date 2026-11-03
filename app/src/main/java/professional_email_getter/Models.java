package professional_email_getter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/*
 * Every plain data type the scraper passes around, in one file since none of
 * them carries enough independent logic to earn its own - this is the one
 * place to look to know a type's shape. Everything below is a package-private
 * TOP-LEVEL type (not nested), so Main.java/Scraper.java use
 * District, School, EmailConfidence, etc. directly with no import and no
 * "Models." prefix - they're all in the same package and file boundaries
 * inside a package don't affect visibility in Java.
 */

/**
 * A Maryland public school district's own site, used as the sole entry point
 * for discovery - never a search engine - so results never leave a trusted
 * ".org" domain tree. Adding a new district is meant to be "add one entry
 * here", but {@link DiscoveryMode} exists because that promise only holds up
 * to a point: three real directory pages turned out to need three genuinely
 * different DOM strategies, verified by hand, not guessed.
 *
 * @param hostSignals            domain suffixes that confirm a visited page/email
 *                               really belongs to this district (checked via
 *                               {@code endsWith}, so a suffix also covers subdomains).
 * @param linkTextPattern        DIRECT_LINK only: regex/substring the anchor's own
 *                               text must contain, e.g. "High School".
 * @param sectionHeadingText     TAB_PANEL_SCHOOL_LIST only: the exact visible text of
 *                               the tab whose panel to read, e.g. "High Schools".
 * @param cardClassMarker        CARD_WITH_HEADING only: CSS class that marks a card
 *                               as this school level, e.g. "sch-card__hs".
 * @param cardNameHeadingClass   CARD_WITH_HEADING only: CSS class of the heading
 *                               inside a card that holds the school's name.
 */
record District(
    String code,
    String name,
    String homepageUrl,
    String directoryUrl,
    List<String> hostSignals,
    DiscoveryMode discoveryMode,
    String linkTextPattern,
    String sectionHeadingText,
    String cardClassMarker,
    String cardNameHeadingClass
) {
}

record School(String name, String districtCode, String homepageUrl) {
}

record ClubMatch(String clubName, String email, EmailConfidence emailConfidence, String sourceUrl) {
}

/**
 * Three real school-district directory pages, three different DOM shapes -
 * verified by hand against MCPS, HCPSS, and FCPS before writing any discovery
 * code, rather than assuming one generic heuristic would fit all of them.
 */
enum DiscoveryMode {

    /**
     * The directory page links straight to each high school's own site, and
     * the link's own text names the school (e.g. FCPS: {@code <a href="https:
     * //fhs.sites.fcps.org/">Frederick High School</a>}). Filter anchors by
     * {@link District#linkTextPattern()}, use the href as-is.
     */
    DIRECT_LINK,

    /**
     * The district's own curated "activities at your school" page (e.g.
     * MCPS), which groups schools under browser tabs (a nav anchor whose
     * text is {@link District#sectionHeadingText()}, e.g. "High Schools",
     * linking to a {@code <div id="panelNN">}). Every school inside that
     * panel is a {@code class="schoolName"} anchor whose href already points
     * AT the school's real club/activity page directly - no second hop
     * needed, and strictly better than guessing from a bare homepage. A
     * school listed with no href (a specialty program with no published
     * club page) is skipped rather than invented.
     */
    TAB_PANEL_SCHOOL_LIST,

    /**
     * The directory renders one "card" per school (e.g. HCPSS), each card
     * carrying a level marker in its class list ({@link District#cardClassMarker()},
     * e.g. "sch-card__hs"), a name heading ({@link District#cardNameHeadingClass()}),
     * and a website link inside the same card.
     */
    CARD_WITH_HEADING
}

/** Accumulates one school's matched clubs and catch-all emails during a scrape. */
class SchoolResult {

    final String schoolName;
    final String districtCode;
    final Map<String, EmailConfidence> allEmails = new LinkedHashMap<>();
    private final Map<String, ClubMatch> clubMatchesByNormalizedName = new LinkedHashMap<>();
    boolean districtConfirmed = false;

    SchoolResult(String schoolName, String districtCode) {
        this.schoolName = schoolName;
        this.districtCode = districtCode;
    }

    void addEmail(String email, EmailConfidence confidence) {
        allEmails.putIfAbsent(email, confidence);
    }

    /**
     * Keeps at most one match per club name. On a name collision, replaces
     * the stored email/confidence/source only when the new email is
     * strictly better by confidence (NAMED beats NUMERIC beats none) -
     * mirrors {@code ClubMatchRepository}'s DB-side upsert rule so a single
     * run and a re-run behave identically.
     */
    void addClubMatch(String clubName, String email, EmailConfidence emailConfidence, String sourceUrl) {
        String key = clubName.trim().toLowerCase();
        ClubMatch existing = clubMatchesByNormalizedName.get(key);
        if (existing == null) {
            clubMatchesByNormalizedName.put(key, new ClubMatch(clubName, email, emailConfidence, sourceUrl));
            return;
        }
        if (rank(emailConfidence) > rank(existing.emailConfidence())) {
            clubMatchesByNormalizedName.put(key, new ClubMatch(existing.clubName(), email, emailConfidence, sourceUrl));
        }
    }

    private static int rank(EmailConfidence confidence) {
        if (confidence == null) {
            return -1;
        }
        return confidence == EmailConfidence.NAMED ? 1 : 0;
    }

    Iterable<ClubMatch> clubMatches() {
        return clubMatchesByNormalizedName.values();
    }

    boolean hasClubMatches() {
        return !clubMatchesByNormalizedName.isEmpty();
    }
}

/**
 * A school's email directory mixes staff/sponsor accounts (name-shaped local
 * part, e.g. "sandy.p.young@...") with what are almost always student
 * accounts (a bare numeric local part, e.g. "470416@..."). Hand-testing
 * scraped addresses confirmed the split is purely about the local-part shape,
 * not the domain - a numeric local part on either ".org" or ".net" behaved as
 * an unreliable/inactive account, while a name-shaped one on either domain
 * worked fine. Declared in ascending "goodness" order so
 * {@code NAMED.compareTo(NUMERIC) > 0} lets callers pick the better of two
 * candidates with a plain comparison.
 */
enum EmailConfidence {
    NUMERIC,
    NAMED
}

record ClassifiedEmail(String address, EmailConfidence confidence) {

    private static final Pattern NUMERIC_LOCAL_PART = Pattern.compile("^\\d+$");

    static ClassifiedEmail of(String address) {
        int at = address.indexOf('@');
        String localPart = at >= 0 ? address.substring(0, at) : address;
        EmailConfidence confidence = NUMERIC_LOCAL_PART.matcher(localPart).matches()
            ? EmailConfidence.NUMERIC : EmailConfidence.NAMED;
        return new ClassifiedEmail(address, confidence);
    }

    /** Ties keep {@code a} (the earlier-found candidate), matching the old "first wins" behavior. */
    static ClassifiedEmail betterOf(ClassifiedEmail a, ClassifiedEmail b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return b.confidence() == EmailConfidence.NAMED && a.confidence() == EmailConfidence.NUMERIC ? b : a;
    }
}
