package professional_email_getter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/*
 * Everything involved in finding and reading a school's club list, in one
 * file: DistrictRegistry (district seed data), SchoolDiscovery (finds every
 * school on a district's directory page), AntiBotHandler ("Verify you are
 * human" walls), ContentExtractor (regex extraction + URL/host helpers), and
 * SchoolScraper (drill-down navigation + scoring). All package-private -
 * only Main.java calls into this file from outside it.
 */

/**
 * Every Maryland district this tool knows about. Adding one is meant to be
 * "add an entry here" - but only entries whose directory page has actually
 * been inspected by hand belong in this list; a guessed URL/DOM shape for a
 * district nobody has looked up would silently discover 0 schools (or worse,
 * wrong ones) rather than fail loudly. MCPS, Howard County (HCPSS), and
 * Frederick County (FCPS) are verified. The remaining ~21 Maryland districts
 * are a documented follow-up, not implemented here.
 */
final class DistrictRegistry {

    private DistrictRegistry() {
    }

    // Field order matches the District record in Models.java exactly - each
    // argument below is commented with its parameter name so this reads
    // without having to flip back and forth to the record's javadoc. A
    // `null` means "not used by this district's DiscoveryMode", not
    // "forgot to fill this in".
    // MCPS's Student Engagement office publishes a curated page linking every
    // school straight to its OWN club/activity list (not just its homepage) -
    // a strictly better discovery source than reverse-engineering a school's
    // marketing homepage, and the one this district's own students are
    // pointed to. See DiscoveryMode.TAB_PANEL_SCHOOL_LIST.
    static final District MCPS = new District(
        "MCPS",                                                              // code
        "Montgomery County Public Schools",                                  // name
        "https://www.montgomeryschoolsmd.org/",                              // homepageUrl
        "https://ww2.montgomeryschoolsmd.org/departments/student-engagement/activities.aspx", // directoryUrl
        List.of("montgomeryschoolsmd.org", "mcpsmd.org", "mcpsmd.net"),      // hostSignals
        DiscoveryMode.TAB_PANEL_SCHOOL_LIST,                                 // discoveryMode
        null,                                                                // linkTextPattern (DIRECT_LINK only)
        "High Schools",                                                      // sectionHeadingText (tab label)
        null,                                                                // cardClassMarker (CARD_WITH_HEADING only)
        null                                                                 // cardNameHeadingClass (CARD_WITH_HEADING only)
    );

    static final District HCPSS = new District(
        "HCPSS",                                                             // code
        "Howard County Public School System",                                // name
        "https://www.hcpss.org/",                                            // homepageUrl
        "https://www.hcpss.org/schools/",                                    // directoryUrl
        List.of("hcpss.org"),                                                // hostSignals
        DiscoveryMode.CARD_WITH_HEADING,                                     // discoveryMode
        null,                                                                // linkTextPattern (DIRECT_LINK only)
        null,                                                                // sectionHeadingText (TAB_PANEL_SCHOOL_LIST only)
        "sch-card__hs",                                                      // cardClassMarker
        "sch-card__name"                                                     // cardNameHeadingClass
    );

    static final District FCPS = new District(
        "FCPS",                                                              // code
        "Frederick County Public Schools",                                   // name
        "https://www.fcps.org/",                                             // homepageUrl
        "https://www.fcps.org/schools",                                      // directoryUrl
        List.of("fcps.org"),                                                 // hostSignals
        DiscoveryMode.DIRECT_LINK,                                           // discoveryMode
        "High School",                                                       // linkTextPattern
        null,                                                                // sectionHeadingText (TAB_PANEL_SCHOOL_LIST only)
        null,                                                                // cardClassMarker (CARD_WITH_HEADING only)
        null                                                                 // cardNameHeadingClass (CARD_WITH_HEADING only)
    );

    // BCPS's directory page ("High Schools" heading, flat list of anchors
    // whose own text is the school name) is a plain DIRECT_LINK shape, same as
    // FCPS - verified via raw curl fetch of bcps.org/schools. A handful of
    // specialty-named schools ("Patapsco High School and Center for the Arts",
    // "Western School Of Technology") won't match the "High School" suffix -
    // known gap, not a bug, see README's DIRECT_LINK caveat.
    static final District BCPS = new District(
        "BCPS",                                                              // code
        "Baltimore County Public Schools",                                   // name
        "https://www.bcps.org/",                                             // homepageUrl
        "https://www.bcps.org/schools",                                      // directoryUrl
        List.of("bcps.org"),                                                 // hostSignals
        DiscoveryMode.DIRECT_LINK,                                           // discoveryMode
        "High School",                                                       // linkTextPattern
        null,                                                                // sectionHeadingText (TAB_PANEL_SCHOOL_LIST only)
        null,                                                                // cardClassMarker (CARD_WITH_HEADING only)
        null                                                                 // cardNameHeadingClass (CARD_WITH_HEADING only)
    );

    // Carroll County's directory is Finalsite-CMS static markup (same
    // DIRECT_LINK anchor shape as FCPS/BCPS) sitting behind a Cloudflare edge
    // challenge that blocks plain curl - verified via a Wayback Machine
    // snapshot of the underlying HTML. Playwright drives a real browser, which
    // clears a standard Cloudflare JS challenge on its own, so this should
    // still resolve live even though curl couldn't reach it directly.
    static final District CARROLL = new District(
        "CARROLL",                                                           // code
        "Carroll County Public Schools",                                     // name
        "https://www.carrollk12.org/",                                       // homepageUrl
        "https://www.carrollk12.org/about/our-schools",                      // directoryUrl
        List.of("carrollk12.org"),                                           // hostSignals
        DiscoveryMode.DIRECT_LINK,                                           // discoveryMode
        "High School",                                                       // linkTextPattern
        null,                                                                // sectionHeadingText (TAB_PANEL_SCHOOL_LIST only)
        null,                                                                // cardClassMarker (CARD_WITH_HEADING only)
        null                                                                 // cardNameHeadingClass (CARD_WITH_HEADING only)
    );

    // Harford County's sitewide nav dropdown lists every high school as a
    // DIRECT_LINK anchor too - verified via raw curl. Anchor text wraps across
    // lines ("Aberdeen High\n    School"), but SchoolDiscovery's stripTags
    // already collapses whitespace before the suffix check, so no extra
    // handling is needed here.
    static final District HARFORD = new District(
        "HARFORD",                                                           // code
        "Harford County Public Schools",                                     // name
        "https://www.hcps.org/",                                             // homepageUrl
        "https://www.hcps.org/Schools/High/Default.aspx",                    // directoryUrl
        List.of("hcpsschools.org", "hcps.org"),                              // hostSignals
        DiscoveryMode.DIRECT_LINK,                                           // discoveryMode
        "High School",                                                       // linkTextPattern
        null,                                                                // sectionHeadingText (TAB_PANEL_SCHOOL_LIST only)
        null,                                                                // cardClassMarker (CARD_WITH_HEADING only)
        null                                                                 // cardNameHeadingClass (CARD_WITH_HEADING only)
    );

    static final List<District> ALL = List.of(MCPS, HCPSS, FCPS, BCPS, CARROLL, HARFORD);

    static District byCode(String code) {
        return ALL.stream()
            .filter(d -> d.code().equalsIgnoreCase(code))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException(
                "Unknown district code '" + code + "'. Known: " + ALL.stream().map(District::code).toList()));
    }
}

/**
 * Enumerates every high school listed on a district's own official directory
 * page - the autonomous-research entry point that replaces a hand-curated
 * per-school URL map. Three real directory pages were inspected by hand
 * before writing this (raw HTML, not an assumption): each needs a genuinely
 * different extraction strategy (see {@link DiscoveryMode}), so this class
 * dispatches on {@link District#discoveryMode()} rather than applying one
 * generic heuristic that would silently return zero results for two of the
 * three.
 */
final class SchoolDiscovery {

    private SchoolDiscovery() {
    }

    // Shared by all three discovery modes: an anchor's visible text isn't
    // always a flat run of characters - e.g. MCPS wraps part of some school
    // names in a <span> (<a href="..."><span>Montgomery</span> Blair</a>).
    // Capturing the inner HTML non-greedily up to the anchor's own closing
    // tag (rather than stopping at the first '<') and stripping tags out of
    // it afterward means those schools are no longer silently dropped.
    private static final Pattern ANCHOR_PATTERN = Pattern.compile(
        "<a\\b[^>]*\\bhref=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static String stripTags(String html) {
        return html.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
    }

    static List<School> discoverHighSchools(Page page, District district) {
        page.navigate(district.directoryUrl());
        page.waitForTimeout(3000);
        AntiBotHandler.handle(page);
        return extractFromLoadedPage(page, district);
    }

    static List<School> extractFromLoadedPage(Page page, District district) {
        String html = page.content();

        List<School> schools = switch (district.discoveryMode()) {
            case DIRECT_LINK -> discoverDirectLink(page, html, district);
            case TAB_PANEL_SCHOOL_LIST -> discoverTabPanelSchoolList(page, html, district);
            case CARD_WITH_HEADING -> discoverCardWithHeading(html, district);
        };

        if (schools.isEmpty()) {
            // Zero results is a loud failure, not a silent fallback to
            // anything else - the whole point of district-only discovery is
            // that results never leave a trusted domain.
            System.err.println("WARNING: discovered 0 schools for " + district.code()
                + " at " + district.directoryUrl() + " - directory page structure may have changed.");
        }
        return schools;
    }

    // ---- DIRECT_LINK: e.g. FCPS - anchor text itself names the school, href is the real site. ----
    private static List<School> discoverDirectLink(Page page, String html, District district) {
        String suffix = district.linkTextPattern().toLowerCase();

        Map<String, School> byUrl = new LinkedHashMap<>();
        Matcher matcher = ANCHOR_PATTERN.matcher(html);
        while (matcher.find()) {
            String name = stripTags(matcher.group(2));
            // A real school name ENDS with the pattern (e.g. "Brunswick High
            // School"); requiring a suffix match rather than a plain
            // "contains" excludes unrelated same-page links that happen to
            // mention it mid-sentence, e.g. a "High School Programs" nav link.
            if (name.isEmpty() || !name.toLowerCase().endsWith(suffix)) {
                continue;
            }
            String resolved = ContentExtractor.resolveUrl(page.url(), matcher.group(1));
            if (resolved != null) {
                byUrl.putIfAbsent(resolved, new School(name, district.code(), resolved));
            }
        }
        return new ArrayList<>(byUrl.values());
    }

    private static final Pattern CLASS_ATTR = Pattern.compile("\\bclass=\"[^\"]*\\bschoolName\\b[^\"]*\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF_ATTR = Pattern.compile("\\bhref=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);

    // ---- TAB_PANEL_SCHOOL_LIST: e.g. MCPS's own "Activities at Your School"
    //      page - schools sit under a browser tab (a nav anchor whose text is
    //      sectionHeadingText, e.g. "High Schools", linking to a
    //      <div id="panelNN">). Every school inside that panel is a
    //      class="schoolName" anchor whose href already IS the school's real
    //      club/activity page - no second hop needed. ----
    private static List<School> discoverTabPanelSchoolList(Page page, String html, District district) {
        Matcher tabMatcher = Pattern.compile(
            "<a\\b[^>]*\\bhref=\"#([^\"]+)\"[^>]*>\\s*" + Pattern.quote(district.sectionHeadingText()) + "\\s*</a>",
            Pattern.CASE_INSENSITIVE).matcher(html);
        if (!tabMatcher.find()) {
            return List.of();
        }
        String panelId = tabMatcher.group(1);

        Matcher panelStartMatcher = Pattern.compile(
            "<div\\b[^>]*\\bid=\"" + Pattern.quote(panelId) + "\"[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        if (!panelStartMatcher.find()) {
            return List.of();
        }
        int sectionStart = panelStartMatcher.end();
        Matcher nextPanelMatcher = Pattern.compile("class=\"[^\"]*\\btab-pane\\b", Pattern.CASE_INSENSITIVE)
            .matcher(html);
        int sectionEnd = nextPanelMatcher.find(sectionStart) ? nextPanelMatcher.start() : html.length();
        String section = html.substring(sectionStart, sectionEnd);

        Pattern anchorTag = Pattern.compile("<a\\b([^>]*)>(.*?)</a>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher anchorMatcher = anchorTag.matcher(section);

        List<School> schools = new ArrayList<>();
        while (anchorMatcher.find()) {
            String attrs = anchorMatcher.group(1);
            if (!CLASS_ATTR.matcher(attrs).find()) {
                continue;
            }
            String name = stripTags(anchorMatcher.group(2));
            Matcher hrefMatcher = HREF_ATTR.matcher(attrs);
            // A school listed with no href (e.g. a specialty program MCPS
            // hasn't published a club page for) is skipped, not invented -
            // same "loud zero, no silent fallback" principle as the rest of
            // discovery.
            if (name.isEmpty() || !hrefMatcher.find() || hrefMatcher.group(1).isBlank()) {
                continue;
            }
            String resolved = ContentExtractor.resolveUrl(page.url(), hrefMatcher.group(1));
            if (resolved != null) {
                schools.add(new School(name, district.code(), resolved));
            }
        }
        return schools;
    }

    // ---- CARD_WITH_HEADING: e.g. HCPSS - one "card" per school, name in a
    //      heading, website link elsewhere in the same card. ----
    private static List<School> discoverCardWithHeading(String html, District district) {
        Pattern cardStart = Pattern.compile(
            "class=\"[^\"]*\\b" + Pattern.quote(district.cardClassMarker()) + "\\b[^\"]*\"");
        Pattern namePattern = Pattern.compile(
            "<h[1-6][^>]*\\bclass=\"[^\"]*\\b" + Pattern.quote(district.cardNameHeadingClass()) + "\\b[^\"]*\"[^>]*>(.*?)</h[1-6]>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        String hostSignal = district.hostSignals().get(0);
        Pattern linkPattern = Pattern.compile(
            "href=\"(https://[a-z0-9.-]*" + Pattern.quote(hostSignal) + "[^\"]*)\"", Pattern.CASE_INSENSITIVE);

        int cardWindowSize = 3000;
        List<School> schools = new ArrayList<>();
        Matcher cardMatcher = cardStart.matcher(html);
        while (cardMatcher.find()) {
            int windowStart = cardMatcher.end();
            int windowEnd = Math.min(html.length(), windowStart + cardWindowSize);
            String window = html.substring(windowStart, windowEnd);

            Matcher nameMatcher = namePattern.matcher(window);
            Matcher linkMatcher = linkPattern.matcher(window);
            if (nameMatcher.find() && linkMatcher.find()) {
                schools.add(new School(stripTags(nameMatcher.group(1)), district.code(), linkMatcher.group(1)));
            }
        }
        return schools;
    }
}

/**
 * Handles a "Verify you are human" wall on any page navigation, regardless of
 * source - a district's own site can still show one occasionally.
 */
final class AntiBotHandler {

    private AntiBotHandler() {
    }

    private static final List<String> CHALLENGE_CLICK_SELECTORS = List.of(
        "button",
        "input[type=checkbox]",
        "[role=checkbox]"
    );

    private static final List<String> ANTIBOT_SIGNAL_PHRASES = List.of(
        "Verify you are human",
        "Please solve the challenge below to continue",
        "One last step",
        // Cloudflare's own managed-challenge interstitial (e.g. Carroll
        // County) doesn't say "Verify you are human" anywhere - its title is
        // literally "Just a moment..." and the body carries this fixed phrase
        // while its JS-driven auto-clearance runs. Without this, isBlocked()
        // silently returns false on that page, and findDrilldownLink happily
        // follows the interstitial's own cloudflare.com branding link instead
        // of waiting for the real site to load.
        "Just a moment",
        "Checking your browser",
        "Enable JavaScript and cookies to continue"
    );

    private static final int ANTIBOT_MAX_WAIT_MS = 60_000;
    private static final int ANTIBOT_POLL_INTERVAL_MS = 2_000;
    private static final int SETTLE_AFTER_CLEAR_MS = 2_000;

    /** @return true if the page is still behind the wall after every recovery attempt. */
    static boolean handle(Page page) {
        if (!isBlocked(page)) {
            return false;
        }

        System.out.println("Anti-bot wall detected! Trying a simple click...");
        boolean clicked = tryClickChallenge(page);
        if (clicked) {
            page.waitForTimeout(2000);
        } else {
            System.out.println("Could not find a clickable button/checkbox.");
        }

        if (isBlocked(page)) {
            System.out.println("Still blocked - please finish verification manually in the browser window now...");
            long waited = 0;
            while (waited < ANTIBOT_MAX_WAIT_MS && isBlocked(page)) {
                page.waitForTimeout(ANTIBOT_POLL_INTERVAL_MS);
                waited += ANTIBOT_POLL_INTERVAL_MS;
            }
        }

        if (isBlocked(page)) {
            System.out.println("Still blocked after waiting; moving on anyway.");
            ContentExtractor.captureDebugScreenshot(page, "antibot_" + page.url());
            return true;
        }
        System.out.println("Verification cleared, continuing.");
        page.waitForTimeout(SETTLE_AFTER_CLEAR_MS);
        return false;
    }

    private static boolean tryClickChallenge(Page page) {
        for (Frame frame : page.frames()) {
            for (String selector : CHALLENGE_CLICK_SELECTORS) {
                try {
                    Locator locator = frame.locator(selector).first();
                    if (locator.count() == 0 || !locator.isVisible()) {
                        continue;
                    }
                    locator.click(new Locator.ClickOptions().setTimeout(3000));
                    return true;
                } catch (Exception e) {
                    // Try the next selector/frame.
                }
            }
        }
        return false;
    }

    private static boolean isBlocked(Page page) {
        try {
            if (page.title().contains("Challenge")) {
                return true;
            }
            String content = page.content();
            for (String phrase : ANTIBOT_SIGNAL_PHRASES) {
                if (content.contains(phrase)) {
                    return true;
                }
            }
            for (Frame frame : page.frames()) {
                try {
                    if (frame.locator("text=Verify you are human").count() > 0) {
                        return true;
                    }
                } catch (Exception frameError) {
                    // Cross-origin/detached frames can throw; just skip them.
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}

final class ContentExtractor {

    private ContentExtractor() {
    }

    static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";

    private static final Path DEBUG_SCREENSHOT_DIR = Path.of("debug-screenshots");

    /**
     * Best-effort visual snapshot of whatever the browser is stuck/failing on
     * - the run's own text log can say a page timed out or is still
     * anti-bot-blocked, but not WHY, and a human (or a later Claude session
     * with image-reading tools) can often tell at a glance from a screenshot.
     * Failures here are swallowed - a broken screenshot must never mask the
     * real error that triggered it.
     */
    static void captureDebugScreenshot(Page page, String label) {
        try {
            Files.createDirectories(DEBUG_SCREENSHOT_DIR);
            String safeLabel = label.replaceAll("[^a-zA-Z0-9.-]+", "_");
            if (safeLabel.length() > 80) {
                safeLabel = safeLabel.substring(0, 80);
            }
            Path file = DEBUG_SCREENSHOT_DIR.resolve(Instant.now().toEpochMilli() + "_" + safeLabel + ".png");
            page.screenshot(new Page.ScreenshotOptions().setPath(file).setTimeout(5000));
            System.err.println("  Saved debug screenshot: " + file.toAbsolutePath());
        } catch (Exception e) {
            // Best-effort only, see javadoc above.
        }
    }

    private static final Pattern EMAIL_PATTERN =
        Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    // The (?!(?:Show|More|...)\b) exclusion stops the middle-word span from
    // swallowing UI chrome text (e.g. a "Show more" toggle button) that sits
    // between unrelated text and a club name once innerText flattens a page's
    // card/grid layout into one run of whitespace-separated text. The same
    // exclusion is repeated right before the capture starts - without it, a
    // match could still START on "Show" itself. Word connectors are [ \t]+
    // (same-LINE whitespace), not \s+, so a match can never bridge across a
    // newline into a completely unrelated adjacent line once innerText
    // flattens the page.
    private static final Pattern CLUB_PATTERN = Pattern.compile(
        "\\b(?!(?:Show|More|Less|Read|Click|Here|Details|Info)\\b)"
        + "([A-Z][A-Za-z&'.-]*(?:[ \\t]+(?!(?:Show|More|Less|Read|Click|Here|Details|Info)\\b)[A-Za-z&'.-]+){0,3}[ \\t]+"
        + "(?:Club|Team|Society|Association|Council|Committee|Coalition|Alliance|Initiative|Group|Honor Society))\\b"
    );

    // Best-effort filter for environmental and donation/community-service
    // clubs (e.g. Key Club, Circle K, Green Team, Recycling Club) - NOT
    // general-interest/affinity/support clubs (e.g. "Empower Her") that just
    // happen to share a page with one of these. Tune this list freely - it's
    // a plain substring/keyword match, case-insensitive, checked against the
    // CLUB NAME ITSELF (never a description/category column elsewhere on the
    // page or row), so a name has to actually look like one of these to match.
    static final List<String> INTEREST_KEYWORDS = List.of(
        // Environmental / "green" clubs
        "environmental", "environment", "green", "sustainability", "sustainable",
        "recycl", "climate", "eco", "conservation", "earth", "garden", "greenhouse",

        // Kiwanis-family and other classic donation/community-service clubs
        "key club", "circle k", "builders club", "aktion club", "k-kids", "kiwanis",
        "interact club", "leo club", "red cross", "donation", "donate",
        "charity", "charitable", "philanthropy", "community service", "volunteer",
        "fundraising", "fundraiser"
    );

    private static final int EMAIL_PROXIMITY_WINDOW = 300;

    private static final Pattern ROOM_OR_TIME_CODE = Pattern.compile(
        "^[A-Za-z]{0,2}\\d{2,4}[A-Za-z]?$|^\\d{1,2}:\\d{2}$"
    );

    // ---- URL helpers ----

    static String resolveUrl(String baseUrl, String href) {
        try {
            return URI.create(baseUrl).resolve(href).toString();
        } catch (Exception e) {
            return href.startsWith("http") ? href : null;
        }
    }

    static boolean isPdfUrl(String url) {
        return url.toLowerCase().contains(".pdf");
    }

    static boolean isGoogleSheetsUrl(String url) {
        return url.contains("docs.google.com/spreadsheets/");
    }

    private static final Pattern SHEETS_ID_PATTERN = Pattern.compile("/spreadsheets/d/([a-zA-Z0-9_-]+)");

    private static String toGoogleSheetsCsvExportUrl(String url) {
        Matcher matcher = SHEETS_ID_PATTERN.matcher(url);
        if (matcher.find()) {
            return "https://docs.google.com/spreadsheets/d/" + matcher.group(1) + "/export?format=csv";
        }
        return url;
    }

    // A Google Doc's edit view renders its text via canvas, not real DOM, so
    // page.innerText() sees none of it - a school's club list published this
    // way would otherwise silently extract as empty. The plain-text export
    // endpoint sidesteps the renderer entirely (works for any publicly
    // viewable doc, no login needed), same trick as the Sheets CSV export.
    static boolean isGoogleDocUrl(String url) {
        return url.contains("docs.google.com/document/");
    }

    private static final Pattern DOCS_ID_PATTERN = Pattern.compile("/document/d/([a-zA-Z0-9_-]+)");

    private static String toGoogleDocsTextExportUrl(String url) {
        Matcher matcher = DOCS_ID_PATTERN.matcher(url);
        if (matcher.find()) {
            return "https://docs.google.com/document/d/" + matcher.group(1) + "/export?format=txt";
        }
        return url;
    }

    // Google Slides has the same canvas-rendering problem as Docs, but no
    // plain-text export - only a PDF export, which the existing PDF pipeline
    // (extractFromPdf) already knows how to read via PDFBox.
    static boolean isGoogleSlidesUrl(String url) {
        return url.contains("docs.google.com/presentation/");
    }

    private static final Pattern SLIDES_ID_PATTERN = Pattern.compile("/presentation/d/([a-zA-Z0-9_-]+)");

    static String toGoogleSlidesPdfExportUrl(String url) {
        Matcher matcher = SLIDES_ID_PATTERN.matcher(url);
        if (matcher.find()) {
            return "https://docs.google.com/presentation/d/" + matcher.group(1) + "/export/pdf";
        }
        return url;
    }

    // ---- District confirmation ----

    /**
     * Confirms a visited page/email actually belongs to the district being
     * scraped (checked against that district's own host signals), so results
     * can't be silently confused with a same-named school in a different
     * district/state.
     */
    static void markFromUrl(SchoolResult result, String url, List<String> hostSignals) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return;
            }
            host = host.toLowerCase();
            for (String signal : hostSignals) {
                if (host.endsWith(signal)) {
                    result.districtConfirmed = true;
                    return;
                }
            }
        } catch (Exception e) {
            // Unparseable URL - leave confirmation as-is.
        }
    }

    static void markFromEmail(SchoolResult result, String email, List<String> hostSignals) {
        String lower = email.toLowerCase();
        for (String signal : hostSignals) {
            if (lower.endsWith("@" + signal) || lower.contains("@" + signal)) {
                result.districtConfirmed = true;
                return;
            }
        }
    }

    // ---- Extraction ----

    static void extractFromGoogleSheet(String url, SchoolResult result, List<String> hostSignals) {
        try {
            String csvUrl = toGoogleSheetsCsvExportUrl(url);
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(csvUrl))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                System.err.println("  Sheets export failed (" + response.statusCode() + "): " + csvUrl);
                return;
            }

            extractFromCsvText(response.body(), result, url, hostSignals);
        } catch (Exception e) {
            System.err.println("  Could not fetch Google Sheet " + url + ": " + e.getMessage());
        }
    }

    static void extractFromGoogleDoc(String url, SchoolResult result, List<String> hostSignals) {
        try {
            String txtUrl = toGoogleDocsTextExportUrl(url);
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(txtUrl))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                System.err.println("  Docs export failed (" + response.statusCode() + "): " + txtUrl);
                return;
            }

            extractFromText(response.body(), result, url, hostSignals);
        } catch (Exception e) {
            System.err.println("  Could not fetch Google Doc " + url + ": " + e.getMessage());
        }
    }

    /**
     * A club list published as a spreadsheet gives clean row boundaries, so
     * instead of a +/-N character proximity guess, a name and an email on the
     * SAME row can be paired with much higher confidence. The keyword check
     * runs against the picked CLUB NAME cell only, not the whole row.
     */
    static void extractFromCsvText(String csv, SchoolResult result, String sourceUrl, List<String> hostSignals) {
        for (List<String> row : parseCsv(csv)) {
            String joined = String.join(" ", row);
            if (joined.isBlank()) {
                continue;
            }

            Matcher emailMatcher = EMAIL_PATTERN.matcher(joined);
            ClassifiedEmail best = null;
            while (emailMatcher.find()) {
                ClassifiedEmail candidate = ClassifiedEmail.of(emailMatcher.group());
                result.addEmail(candidate.address(), candidate.confidence());
                markFromEmail(result, candidate.address(), hostSignals);
                best = ClassifiedEmail.betterOf(best, candidate);
            }

            String clubName = pickLikelyClubName(row);
            if (clubName != null && isInterestingClub(clubName)) {
                result.addClubMatch(clubName, best == null ? null : best.address(),
                    best == null ? null : best.confidence(), sourceUrl);
            }
        }
    }

    /**
     * Column order/layout varies wildly between schools' sheets, so there's no
     * safe assumption about which column is "the name". Prefer a cell that
     * itself reads like a club name (matches CLUB_PATTERN, e.g. "Book Club"),
     * since that beats guessing; otherwise fall back to the shortest cell that
     * isn't an email, numeric ID, room code, or meeting time.
     */
    private static String pickLikelyClubName(List<String> row) {
        String byPattern = null;
        String shortest = null;

        for (String field : row) {
            String trimmed = field.trim();
            if (trimmed.isBlank() || trimmed.length() > 60) {
                continue;
            }
            if (EMAIL_PATTERN.matcher(trimmed).find() || trimmed.matches("\\d+")
                || ROOM_OR_TIME_CODE.matcher(trimmed).matches()) {
                continue;
            }

            if (byPattern == null && CLUB_PATTERN.matcher(trimmed).find()) {
                byPattern = trimmed;
            }
            if (shortest == null || trimmed.length() < shortest.length()) {
                shortest = trimmed;
            }
        }

        return byPattern != null ? byPattern : shortest;
    }

    /**
     * A minimal RFC 4180-ish CSV parser. Google Sheets exports quote any cell
     * containing a comma, quote, or newline - a multi-line description cell's
     * embedded newline must NOT be treated as a row boundary.
     */
    static List<List<String>> parseCsv(String csv) {
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;

        int i = 0;
        while (i < csv.length()) {
            char c = csv.charAt(i);
            if (inQuotes) {
                if (c == '"' && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    field.append('"');
                    i += 2;
                    continue;
                } else if (c == '"') {
                    inQuotes = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                currentRow.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') {
                    i++;
                }
                currentRow.add(field.toString());
                field.setLength(0);
                rows.add(currentRow);
                currentRow = new ArrayList<>();
            } else {
                field.append(c);
            }
            i++;
        }
        if (field.length() > 0 || !currentRow.isEmpty()) {
            currentRow.add(field.toString());
            rows.add(currentRow);
        }
        return rows;
    }

    static String getPageText(Page page) {
        try {
            return page.innerText("body");
        } catch (Exception e) {
            return page.content();
        }
    }

    static void extractFromPdf(String url, SchoolResult result, List<String> hostSignals) {
        try {
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());

            if (response.statusCode() != 200) {
                System.err.println("  PDF fetch failed (" + response.statusCode() + "): " + url);
                return;
            }

            try (PDDocument document = Loader.loadPDF(response.body())) {
                String text = new PDFTextStripper().getText(document);
                extractFromText(text, result, url, hostSignals);
            }
        } catch (Exception e) {
            System.err.println("  Could not parse PDF " + url + ": " + e.getMessage());
        }
    }

    static void extractFromText(String text, SchoolResult result, String sourceUrl, List<String> hostSignals) {
        Matcher clubMatcher = CLUB_PATTERN.matcher(text);
        while (clubMatcher.find()) {
            String club = clubMatcher.group(1).trim();
            if (!isInterestingClub(club)) {
                continue;
            }
            ClassifiedEmail nearbyEmail = findNearbyEmail(text, clubMatcher.start(), clubMatcher.end());
            result.addClubMatch(club, nearbyEmail == null ? null : nearbyEmail.address(),
                nearbyEmail == null ? null : nearbyEmail.confidence(), sourceUrl);
        }

        // Every email on the page also goes into a catch-all bucket, since a
        // club's sponsor/teacher email often lives in a separate staff directory
        // rather than right next to the club name.
        Matcher emailMatcher = EMAIL_PATTERN.matcher(text);
        while (emailMatcher.find()) {
            String email = emailMatcher.group();
            String lower = email.toLowerCase();
            if (!lower.endsWith(".png") && !lower.endsWith(".jpg") && !lower.endsWith(".gif")) {
                ClassifiedEmail classified = ClassifiedEmail.of(email);
                result.addEmail(classified.address(), classified.confidence());
                markFromEmail(result, email, hostSignals);
            }
        }
    }

    /**
     * mailto: links rarely show the address as visible text, so
     * extractFromText's plain-text scan misses them entirely. Scan the href
     * attributes directly instead.
     */
    static void extractMailtoEmails(Page page, SchoolResult result, List<String> hostSignals) {
        try {
            List<ElementHandle> mailtoLinks = page.querySelectorAll("a[href^='mailto:']");
            for (ElementHandle anchor : mailtoLinks) {
                String href = anchor.getAttribute("href");
                if (href == null) {
                    continue;
                }
                String address = href.substring("mailto:".length());
                int query = address.indexOf('?');
                if (query >= 0) {
                    address = address.substring(0, query);
                }
                Matcher matcher = EMAIL_PATTERN.matcher(address.trim());
                if (matcher.find()) {
                    ClassifiedEmail classified = ClassifiedEmail.of(matcher.group());
                    result.addEmail(classified.address(), classified.confidence());
                    markFromEmail(result, classified.address(), hostSignals);
                }
            }
        } catch (Exception e) {
            System.err.println("  Could not scan mailto links: " + e.getMessage());
        }
    }

    /**
     * Cloudflare's "email protection" rewrites every visible {@code mailto:}/plain
     * address on a page into a {@code data-cfemail} hex blob (e.g. BCPS school
     * sites hide every staff email this way) - neither the plain-text scan nor
     * the mailto-href scan above can see the real address, only a literal
     * "[email&nbsp;protected]" placeholder. The obfuscation is a published,
     * reversible XOR-with-first-byte cipher (not a security boundary - Cloudflare
     * documents it as spam-bot deterrence), so decoding it is just undoing that
     * cipher, not bypassing any actual protection.
     */
    private static final Pattern CF_EMAIL_HEX = Pattern.compile("data-cfemail=\"([0-9a-fA-F]+)\"");

    static String decodeCloudflareEmail(String hex) {
        int key = Integer.parseInt(hex.substring(0, 2), 16);
        StringBuilder decoded = new StringBuilder();
        for (int i = 2; i < hex.length(); i += 2) {
            int charCode = Integer.parseInt(hex.substring(i, i + 2), 16) ^ key;
            decoded.append((char) charCode);
        }
        return decoded.toString();
    }

    static void extractCloudflareObfuscatedEmails(Page page, SchoolResult result, List<String> hostSignals) {
        Matcher matcher = CF_EMAIL_HEX.matcher(page.content());
        while (matcher.find()) {
            try {
                String email = decodeCloudflareEmail(matcher.group(1));
                Matcher emailMatcher = EMAIL_PATTERN.matcher(email);
                if (emailMatcher.find()) {
                    ClassifiedEmail classified = ClassifiedEmail.of(emailMatcher.group());
                    result.addEmail(classified.address(), classified.confidence());
                    markFromEmail(result, classified.address(), hostSignals);
                }
            } catch (Exception e) {
                // Malformed hex blob - skip it, not worth failing the whole page over.
            }
        }
    }

    private static boolean isInterestingClub(String clubName) {
        String lower = clubName.toLowerCase();
        for (String keyword : INTEREST_KEYWORDS) {
            if (lower.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static ClassifiedEmail findNearbyEmail(String text, int matchStart, int matchEnd) {
        int windowStart = Math.max(0, matchStart - EMAIL_PROXIMITY_WINDOW);
        int windowEnd = Math.min(text.length(), matchEnd + EMAIL_PROXIMITY_WINDOW);

        Matcher emailMatcher = EMAIL_PATTERN.matcher(text.substring(windowStart, windowEnd));
        ClassifiedEmail best = null;
        while (emailMatcher.find()) {
            best = ClassifiedEmail.betterOf(best, ClassifiedEmail.of(emailMatcher.group()));
        }
        return best;
    }
}

/**
 * Runs the same drilldown/extraction pipeline against any school's homepage,
 * regardless of which district discovered it.
 */
final class SchoolScraper {

    private SchoolScraper() {
    }

    private static final List<String> DRILLDOWN_LINK_KEYWORDS = List.of(
        "extracurricular", "club list", "club", "activities", "activity list",
        "organizations", "staff directory", "faculty directory", "directory"
    );

    // A bare school homepage links to far more PDFs than a hand-picked
    // "close to clubs" URL ever did. This is a denylist of the kinds of
    // administrative documents observed winning by format alone during live
    // testing (a Student Code of Conduct, a bell-schedule flyer, a walk-zone
    // map, a Board policy PDF) - not exhaustive.
    private static final List<String> EXCLUDE_LINK_KEYWORDS = List.of(
        "code of conduct", "code-of-conduct", "bell schedule", "bell-schedule",
        "handbook", "cafeteria", "menu", "calendar", "dress code", "attendance",
        "grading", "rights and responsibilities", "/policy/", "mission-and-vision", "farms",
        "walk area", "walk-area", "sip-at-a", "school improvement plan"
    );

    // Was 2 when discovery started from a hand-picked URL already close to
    // the clubs page. Autonomous discovery now starts from a school's bare
    // homepage instead, which needs more hops to reach the same content -
    // bumped accordingly.
    private static final int DRILLDOWN_DEPTH = 4;

    static void scrapeSchool(Page page, School school, District district, SchoolResult result) {
        visitAndExtract(page, school.homepageUrl(), district, result, new HashSet<>(), DRILLDOWN_DEPTH);
    }

    private static void visitAndExtract(Page page, String url, District district, SchoolResult result,
                                         Set<String> visited, int depthRemaining) {
        if (url == null || visited.contains(url)) {
            return;
        }
        visited.add(url);
        ContentExtractor.markFromUrl(result, url, district.hostSignals());

        if (ContentExtractor.isGoogleSheetsUrl(url)) {
            System.out.println("  Following Google Sheets club list: " + url);
            ContentExtractor.extractFromGoogleSheet(url, result, district.hostSignals());
            return;
        }

        if (ContentExtractor.isGoogleDocUrl(url)) {
            System.out.println("  Following Google Doc club list: " + url);
            ContentExtractor.extractFromGoogleDoc(url, result, district.hostSignals());
            return;
        }

        if (ContentExtractor.isGoogleSlidesUrl(url)) {
            System.out.println("  Following Google Slides club list: " + url);
            ContentExtractor.extractFromPdf(ContentExtractor.toGoogleSlidesPdfExportUrl(url), result, district.hostSignals());
            return;
        }

        if (ContentExtractor.isPdfUrl(url)) {
            System.out.println("  Following PDF link: " + url);
            ContentExtractor.extractFromPdf(url, result, district.hostSignals());
            return;
        }

        try {
            // A page can serve a PDF without ".pdf" anywhere in its URL (e.g. a
            // legal-document viewer at a plain-looking path). Relying on the URL
            // string alone would hand that to Chrome's built-in PDF viewer instead
            // of a real page - and that viewer isn't a normal DOM, so the extraction
            // calls below can hang on it indefinitely. Checking the actual
            // response's content-type catches that case regardless of the URL shape.
            Response response = page.navigate(url);
            if (response != null) {
                String contentType = response.headers().getOrDefault("content-type", "").toLowerCase();
                if (contentType.contains("application/pdf")) {
                    System.out.println("  Detected PDF by content-type: " + url);
                    ContentExtractor.extractFromPdf(url, result, district.hostSignals());
                    return;
                }
            }
            page.waitForTimeout(3000);
            // A page still behind the wall after every recovery attempt carries
            // nothing but challenge-page chrome (e.g. Cloudflare's own
            // "cloudflare.com" branding links) - extracting from it finds
            // nothing real, and following its "best" link just wanders off-site
            // instead of giving up on this school cleanly.
            if (AntiBotHandler.handle(page)) {
                return;
            }

            ContentExtractor.extractFromText(ContentExtractor.getPageText(page), result, url, district.hostSignals());
            ContentExtractor.extractMailtoEmails(page, result, district.hostSignals());
            ContentExtractor.extractCloudflareObfuscatedEmails(page, result, district.hostSignals());

            if (depthRemaining > 0) {
                String deeperLink = findDrilldownLink(page, visited);
                if (deeperLink != null) {
                    System.out.println("  Drilling into: " + deeperLink);
                    visitAndExtract(page, deeperLink, district, result, visited, depthRemaining - 1);
                }
            }
        } catch (Exception e) {
            System.err.println("  Could not load " + url + ": " + e.getMessage());
            ContentExtractor.captureDebugScreenshot(page, url);
        }
    }

    /**
     * Scores every candidate link instead of taking the first keyword match.
     * A link's year (if any) is compared against TODAY's date so a stale
     * dated link loses even with nothing else on the page to beat it. A
     * short nav-style label that IS basically just a keyword ("Clubs",
     * "Activities & Clubs") outscores a generic PDF's flat format bonus,
     * which an unrelated same-page PDF would otherwise win by default.
     */
    private static String findDrilldownLink(Page page, Set<String> visited) {
        String bestUrl = null;
        int bestScore = Integer.MIN_VALUE;
        try {
            List<ElementHandle> anchors = page.querySelectorAll("a");
            for (ElementHandle anchor : anchors) {
                String href = anchor.getAttribute("href");
                if (href == null || href.isBlank() || href.startsWith("mailto:") || href.startsWith("tel:")) {
                    // Not a page to navigate into - extractMailtoEmails
                    // already handles mailto: links separately.
                    continue;
                }
                String resolved = ContentExtractor.resolveUrl(page.url(), href);
                if (resolved == null || visited.contains(resolved)) {
                    continue;
                }

                String text = anchor.innerText();
                String lowerText = text == null ? "" : text.toLowerCase();
                String lowerHref = resolved.toLowerCase();
                String normalizedHref = lowerHref.replace("-", "").replace("_", "");

                int score = 0;
                if (ContentExtractor.isGoogleSheetsUrl(resolved) || ContentExtractor.isPdfUrl(resolved)
                        || ContentExtractor.isGoogleDocUrl(resolved) || ContentExtractor.isGoogleSlidesUrl(resolved)) {
                    // A spreadsheet/doc/slides/PDF is a strong, specific "this is
                    // tabular club/contact data" signal.
                    score += 150;
                } else if (lowerHref.contains("sites.google.com")) {
                    score += 40;
                }
                for (String keyword : ContentExtractor.INTEREST_KEYWORDS) {
                    String normalizedKeyword = keyword.replace(" ", "");
                    if (lowerText.contains(keyword) || normalizedHref.contains(normalizedKeyword)) {
                        score += 50;
                        break;
                    }
                }
                boolean shortLabel = text != null && text.trim().length() <= 40;
                boolean substringMatch = false;
                for (String keyword : DRILLDOWN_LINK_KEYWORDS) {
                    if (lowerText.contains(keyword)) {
                        substringMatch = true;
                        break;
                    }
                }
                if (substringMatch && shortLabel) {
                    score += 180;
                } else if (substringMatch) {
                    score += 30;
                }
                for (String keyword : EXCLUDE_LINK_KEYWORDS) {
                    if (lowerText.contains(keyword) || lowerHref.contains(keyword)) {
                        score -= 200;
                        break;
                    }
                }
                score += recencyAdjustment(extractMostRecentYear(lowerText + " " + lowerHref));

                if (score > bestScore) {
                    bestScore = score;
                    bestUrl = resolved;
                }
            }
        } catch (Exception e) {
            System.err.println("  Could not scan for drill-down links: " + e.getMessage());
        }
        return bestUrl;
    }

    private static final Pattern SCHOOL_YEAR_PATTERN = Pattern.compile("\\b(20[1-3]\\d)\\b");

    // A school year spans two calendar years (e.g. "2025-2026"), so a link
    // is "current" if it mentions this year OR last year; anything older is
    // a stale/archived list left over from a prior year.
    private static final int STALE_YEAR_THRESHOLD = Year.now().getValue() - 1;

    private static int extractMostRecentYear(String text) {
        Matcher matcher = SCHOOL_YEAR_PATTERN.matcher(text);
        int best = -1;
        while (matcher.find()) {
            int year = Integer.parseInt(matcher.group(1));
            if (year > best) {
                best = year;
            }
        }
        return best;
    }

    private static int recencyAdjustment(int year) {
        if (year == -1) {
            return 0;
        }
        return year < STALE_YEAR_THRESHOLD ? -300 : 80;
    }
}
