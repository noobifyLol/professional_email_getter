package professional_email_getter;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;

/**
 * Autonomous replacement for the old hand-curated KNOWN_SCHOOL_URLS approach:
 * for each Maryland school district in scope, discover every high school
 * straight from that district's own official site (see {@link
 * SchoolDiscovery}), then run the scrape/extract pipeline ({@link
 * SchoolScraper}) against each one. Every school's results are written
 * straight to the two output CSVs the moment that school finishes - no
 * database in between - so an interrupted run still leaves everything found
 * so far safely on disk instead of losing it.
 *
 * CLI flags (all optional): {@code --district=CODE} to scope to one
 * registered district, {@code --limit=N} to cap how many schools to process.
 */
public class Main {

    private static final Path OUTPUT_CSV = Path.of("school_results.csv");
    private static final Path OUTPUT_EMAILS_CSV = Path.of("school_all_emails.csv");

    public static void main(String[] args) {
        Map<String, String> flags = parseFlags(args);
        List<District> districts = flags.containsKey("district")
            ? List.of(DistrictRegistry.byCode(flags.get("district")))
            : DistrictRegistry.ALL;
        Integer limit = flags.containsKey("limit") ? Integer.parseInt(flags.get("limit")) : null;

        System.out.println("Starting up. A real Chromium browser window is about to open and visit school");
        System.out.println("websites on its own - that's normal, just leave it be and let it work.");
        System.out.println("If a \"Verify you are human\" page ever shows up, click through it yourself");
        System.out.println("and the tool will keep going once it's cleared.");

        try (Playwright playwright = Playwright.create();
             CsvWriters csv = CsvWriters.open(OUTPUT_CSV, OUTPUT_EMAILS_CSV)) {

            Browser browser = playwright.chromium().launch(
                new BrowserType.LaunchOptions().setHeadless(false).setSlowMo(300)
            );
            BrowserContext context = browser.newContext(
                new Browser.NewContextOptions()
                    .setUserAgent(ContentExtractor.USER_AGENT)
                    .setViewportSize(1280, 720)
            );
            Page page = context.newPage();
            // A hard ceiling on every Playwright action (navigate, click, locator
            // waits, ...) - without this, one wedged page (e.g. Chrome's native PDF
            // viewer, a redirect loop, a hung anti-bot challenge) can stall the
            // entire multi-hour run indefinitely instead of just failing that page.
            page.setDefaultTimeout(20_000);
            page.setDefaultNavigationTimeout(20_000);

            for (District district : districts) {
                runDistrict(page, district, limit, csv);
            }

            browser.close();
            System.out.println();
            System.out.println("All done! Open these two files (in the app/ folder) to see the results:");
            System.out.println("  " + OUTPUT_CSV.toAbsolutePath() + "  (matched clubs + sponsor emails)");
            System.out.println("  " + OUTPUT_EMAILS_CSV.toAbsolutePath() + "  (every email address found)");
        } catch (Exception e) {
            System.err.println("Run failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void runDistrict(Page page, District district, Integer limit, CsvWriters csv) {
        System.out.println();
        System.out.println("=== " + district.name() + ": looking up every high school ===");
        List<School> schools = SchoolDiscovery.discoverHighSchools(page, district);
        System.out.println("Found " + schools.size() + " high schools in " + district.name() + ".");

        int processed = 0;
        for (School school : schools) {
            if (limit != null && processed >= limit) {
                System.out.println("Reached --limit=" + limit + " for " + district.code()
                    + " - moving on to the next district.");
                break;
            }

            System.out.println();
            System.out.println("[" + (processed + 1) + "/" + schools.size() + "] " + school.name()
                + "  (" + school.homepageUrl() + ")");
            SchoolResult result = new SchoolResult(school.name(), district.code());
            try {
                SchoolScraper.scrapeSchool(page, school, district, result);
            } catch (Exception e) {
                System.err.println("  Could not finish scraping " + school.name() + ": " + e.getMessage());
            }

            csv.writeSchool(district, school, result);
            System.out.println(result.hasClubMatches()
                ? "  -> found a matching club here."
                : "  -> no matching club found here.");
            processed++;
        }
    }

    private static Map<String, String> parseFlags(String[] args) {
        Map<String, String> flags = new HashMap<>();
        for (String arg : args) {
            if (!arg.startsWith("--")) {
                continue;
            }
            int eq = arg.indexOf('=');
            if (eq < 0) {
                continue;
            }
            flags.put(arg.substring(2, eq), arg.substring(eq + 1));
        }
        return flags;
    }
}

/**
 * Both output CSVs, opened once at startup and written to after every single
 * school (then flushed immediately) rather than assembled in memory and
 * saved only at the very end - so killing the run partway through (or a
 * crash) still leaves every school scraped so far safely readable on disk,
 * instead of losing the whole run's work.
 */
final class CsvWriters implements AutoCloseable {

    private final PrintWriter clubMatches;
    private final PrintWriter allEmails;

    private CsvWriters(PrintWriter clubMatches, PrintWriter allEmails) {
        this.clubMatches = clubMatches;
        this.allEmails = allEmails;
    }

    static CsvWriters open(Path clubMatchesPath, Path allEmailsPath) throws IOException {
        PrintWriter clubMatches = new PrintWriter(clubMatchesPath.toFile(), StandardCharsets.UTF_8);
        clubMatches.println("District,School,DistrictConfirmed,Club,ClubEmail,Confidence,SourceUrl");

        PrintWriter allEmails = new PrintWriter(allEmailsPath.toFile(), StandardCharsets.UTF_8);
        allEmails.println("District,School,Email,Confidence");

        return new CsvWriters(clubMatches, allEmails);
    }

    void writeSchool(District district, School school, SchoolResult result) {
        for (ClubMatch match : result.clubMatches()) {
            clubMatches.println(String.join(",",
                field(district.name()),
                field(school.name()),
                field(result.districtConfirmed ? "true" : "false"),
                field(match.clubName()),
                field(match.email() == null ? "" : match.email()),
                field(match.emailConfidence() == null ? "" : match.emailConfidence().name()),
                field(match.sourceUrl())
            ));
        }
        clubMatches.flush();

        for (var entry : result.allEmails.entrySet()) {
            allEmails.println(String.join(",",
                field(district.name()),
                field(school.name()),
                field(entry.getKey()),
                field(entry.getValue().name())
            ));
        }
        allEmails.flush();
    }

    private static String field(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    @Override
    public void close() {
        clubMatches.close();
        allEmails.close();
    }
}
