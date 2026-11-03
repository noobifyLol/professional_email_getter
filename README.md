# Professional Email Getter

A Java-based bot that researches Maryland public school districts on its own - starting from each district's official site, not a search engine - to find every high school's environmental and donation/community-service club sponsors (Key Club, Circle K, Green Team, Recycling Club, and similar - not general-interest or affinity clubs). Results are written straight to two CSV files as it goes - no database, nothing else to set up.

**Contents:** [Quick Start](#quick-start) · [Districts](#districts) · [Adding a New District](#adding-a-new-district) · [Tuning What Counts as a Match](#tuning-what-counts-as-a-match) · [CLI flags](#cli-flags) · [Output](#output) · [Project Structure](#project-structure) · [Troubleshooting](#troubleshooting)

## Quick Start

Follow these steps in order. No Java or Gradle experience needed - the wrapper script in this folder handles everything for you.

**1. Check you have Java 21 or newer.**
Open a terminal in this folder and run:
```bash
java -version
```
If that fails, or shows a version older than 21, install a JDK first - [Eclipse Temurin](https://adoptium.net/) is a free, reliable option. Come back here once `java -version` shows 21+.

**2. Run a small test first**, so you're not waiting a long time before seeing whether it works:
```bash
.\gradlew.bat run --args="--district=MCPS --limit=3"
```
(On Mac/Linux, use `./gradlew run --args="--district=MCPS --limit=3"` instead - same idea, just a different way of typing it.)

This tells the tool: only look at the MCPS district, and stop after 3 schools. It's just for testing - step 5 below explains how to run it for real once this works.

- **The very first time you run this**, it needs to download some things it depends on (Gradle's own files, and a Chromium browser for Playwright to drive) - this can take a few minutes and needs an internet connection. Every run after that starts much faster.

**3. Let it work.** A real Chromium browser window will pop up on its own and start visiting school websites. This is expected - don't close it, don't click around in it, just let it run in the background while you do something else.

- **If you see a "Verify you are human" page** in that browser window, that's the one time you need to step in: click the checkbox yourself. The tool will notice and keep going automatically once it's cleared.

**4. When it says "All done!"**, open these two files - they'll be in the `app/` folder inside this project:
- **`school_results.csv`** - the actual results: each matching club, its sponsor's email, and how confident the tool is in that email. This is the file you'll use.
- **`school_all_emails.csv`** - every email address the tool saw on any page it visited, in case a club's email didn't get picked up automatically and you want to look it up by hand.

Both are regular CSV files - double-click to open them in Excel, Google Sheets, or any spreadsheet program.

**5. Happy with the test?** Run it for real by dropping `--limit` (and `--district`, to cover every registered district) - or see [CLI flags](#cli-flags) and [Districts](#districts) below for other options. A full run takes a while - see [Performance](#performance-expect-a-long-run) before you start one, so it doesn't catch you by surprise.

**A couple of things to know:**
- Every time you run the tool, `school_results.csv` and `school_all_emails.csv` get **overwritten** with that run's fresh results - they're not included in this project until you run it yourself, and they're not kept between runs. If you want to keep a copy of one run's results, copy the CSV files somewhere else before running again.
- These files contain real people's email addresses, so they're deliberately excluded from this project's git history - never commit them.

Everything past this point is reference detail - come back to it as needed, you don't have to read it all up front.

## Overview

For each district in scope, the tool starts at that district's own official school-directory page and discovers every high school listed there - no search engine, no hand-maintained per-school URL list. It then runs the same club-list pipeline against each discovered school: follow drill-down links (scored to prefer a linked Google Sheet/PDF, a link that's clearly labeled "Clubs"/"Activities", and current-year sources over stale ones), extract emails and club names, and keep only environmental/donation-related clubs.

An earlier version routed every query through a Bing search first. That was dropped after live testing showed Bing serving inconsistent, sometimes irrelevant results and an escalating anti-bot challenge to repeated automated queries - not fixable by scraper logic. District-directory discovery replaced it entirely: results never leave a trusted `.org` domain tree, and it scales to every high school in a district instead of a hand-picked few.

## Districts

Three districts are wired up and verified against their real directory pages:

| Code | District | Directory page |
|---|---|---|
| `MCPS` | Montgomery County Public Schools | `ww2.montgomeryschoolsmd.org/schools/` |
| `HCPSS` | Howard County Public School System | `www.hcpss.org/schools/` |
| `FCPS` | Frederick County Public Schools | `www.fcps.org/schools` |

Each of these three directory pages turned out to have a genuinely different HTML structure, so discovery logic (`SchoolDiscovery` in `Scraper.java`) supports three strategies (`DiscoveryMode` in `Models.java`) rather than one generic heuristic:

- **`DIRECT_LINK`** (FCPS) - the directory links straight to each school's own site, and the link text itself says "X High School".
- **`SECTION_HEADING`** (MCPS) - schools are grouped under a "High Schools" heading with plain-named links to an internal overview page; a second hop follows that overview page's own "Website" link to reach the school's real site.
- **`CARD_WITH_HEADING`** (HCPSS) - one card per school, with the name in a heading and a "Web Site" link elsewhere in the same card.

The remaining ~21 Maryland districts aren't implemented yet - see below for how to add one.

## Adding a New District

The registry is designed so this is a config change, not new code - **but only after you've actually looked at the district's real directory page**, not guessed. An unverified URL/DOM shape will either discover 0 schools (the tool fails loudly, on purpose - see [Troubleshooting](#troubleshooting)) or discover the wrong thing silently. Budget 15-20 minutes for this, most of it spent looking at real HTML.

**Step 1 - Find the district's official school directory page.** Search `"<District Name>" list of schools` and look for a page on the district's own `.org`/`.us` domain that links to every school (not a PDF-only list - you need clickable links). MCPS/HCPSS/FCPS were all found this way.

**Step 2 - Look at its real HTML**, not just how it renders:
```bash
curl -s -A "Mozilla/5.0" "https://example-district.org/schools/" -o directory.html
```
Then search that file for a couple of known high school names to see how they're marked up - specifically:
- Does the anchor's own text say "X High School"? → **`DIRECT_LINK`**
- Are schools grouped under a heading like `<h2>High Schools</h2>`, with plain-named links below it that go to some *other* page on the same domain (not the school's own site)? → **`SECTION_HEADING`** - also check whether that intermediate page has a distinctly-`id`'d link to the real external site (MCPS's overview pages do: `id="...hypWebSite"`).
- Is there one repeated "card" block per school, with a level-marker CSS class (e.g. `sch-card__hs`) and a separate name heading? → **`CARD_WITH_HEADING`**

If it matches none of these three shapes, `SchoolDiscovery` (in `Scraper.java`) itself needs a new case - open an issue/PR rather than forcing a bad fit.

**Step 3 - Add the entry** to `DistrictRegistry` (top of `Scraper.java`), following the existing `MCPS`/`HCPSS`/`FCPS` examples as a template - each `District` field is documented on the `District` record in `Models.java` with which discovery mode uses it (the registry entries themselves have an inline comment naming every argument, so you shouldn't need to cross-reference the record itself just to fill one in). Add your new constant to the `ALL` list.

**Step 4 - Verify it for real**, the same way this session verified MCPS/HCPSS/FCPS:
```bash
.\gradlew.bat run --args="--district=YOURCODE --limit=3"
```
Check the console output: did it discover a plausible number of schools (not 0, not absurdly high)? Did it navigate to each school's real homepage? Open the resulting `school_results.csv` and sanity-check a row or two against the school's actual website.

## Tuning What Counts as a Match

`INTEREST_KEYWORDS` in `Scraper.java` (on `ContentExtractor`) is the full list of what counts as an environmental/donation club - tune it freely, it's a plain case-insensitive substring list. It's checked against a candidate club's **own name only**, never a description or category elsewhere on the page, so a general-interest club that merely sits near a donation club on the same page won't get pulled in by accident. If you want a different category of club entirely (not environmental/donation), this is the one list to replace.

## CLI flags

All optional; pass via `--args="..."` with Gradle, e.g. `.\gradlew.bat run --args="--district=MCPS --limit=5"`.

- `--district=CODE` - scope to one district (`MCPS`, `HCPSS`, or `FCPS`) instead of running all of them. Strongly recommended while testing - a full multi-district run can take well over an hour (see below).
- `--limit=N` - stop after processing N schools in each district. Good for a fast smoke test.

## Performance: expect a long run

Each school involves a real, slowed-down (`SlowMo(300)`) browser navigation, and any anti-bot wall can add up to a 60-second manual-solve wait. A single district can have 10-25+ high schools, so a full district run can easily take 20-40+ minutes, and all three districts together can exceed an hour. Use `--district` and `--limit` while iterating. Results are written to the CSVs as each school finishes (not just at the very end), so if you need to stop partway through, whatever's already in the CSVs is safe to use - you'll just be missing the schools it hadn't reached yet.

## Features

✨ **Key Capabilities:**
- 🤖 Autonomous discovery - starts at a district's own official site and finds every high school itself; no hand-maintained per-school URL list (see [Districts](#districts))
- 📝 Straight to CSV - each school's results are written to disk the moment that school finishes, no database or extra setup involved (see [Output](#output))
- 🏫 District confirmation - every visited page/email is checked against that district's own host domains so results can't be silently confused with a same-named school elsewhere
- 📊 Google Sheets/Docs/Slides club-list support - many club pages link out to a Google Sheet, Doc, or Slides deck; each is fetched via its plain-text/CSV/PDF export (not scraped as a live web app), sidestepping the fact that Google's own edit views often don't expose their text to a scraper at all
- 📄 PDF club-list support via Apache PDFBox
- 🔗 Scored drill-down link following - prefers links to a Sheet/Doc/Slides/PDF, a short nav label that's basically just "Clubs"/"Activities", and current-year sources over stale or clearly-irrelevant ones (a denylist keeps common administrative PDFs - handbooks, bell schedules, code of conduct - from winning by format alone)
- 🎯 Club matching filtered to environmental and donation/community-service clubs by keyword - see [Tuning What Counts as a Match](#tuning-what-counts-as-a-match)
- 📧 Two-file CSV output: matched clubs in one file, every email found in a separate one-row-per-email file (see [Output](#output))
- 🌐 Custom user-agent and viewport simulation for realistic browsing

## Email confidence

Hand-testing scraped addresses found that an email whose part before the `@` is **pure digits** (e.g. `470416@mcpsmd.net`) is almost always a student's account - unreliable, sometimes inactive after graduation - regardless of which domain it's on. A name-shaped address (e.g. `sandy.p.young@mcpsmd.net`) works reliably on the *same* domain. So every email is classified:

- **`NAMED`** - local part isn't pure digits. Treated as a staff/sponsor-style address.
- **`NUMERIC`** - local part is pure digits. Likely a student account.

When a club has more than one candidate email nearby, the `NAMED` one is kept as the primary contact; a `NUMERIC` one is only used if nothing better is available - and it's always still included, never silently dropped, with its confidence visible in both CSV exports so you can tell at a glance which contacts are less reliable.

## Requirements

- **Java 21** or higher
- **Gradle 8.x** or higher (the included `gradlew`/`gradlew.bat` wrapper downloads this for you - you don't need Gradle installed separately)
- Internet connection for web scraping
- Chromium browser (downloaded automatically by Playwright on first run)

## Installation

1. **Clone the repository:**
   ```bash
   git clone <repository-url>
   cd professional_email_getter
   ```

2. **Install dependencies:**
   ```bash
   ./gradlew build
   ```
   On Windows:
   ```bash
   .\gradlew.bat build
   ```

## Usage

```bash
./gradlew run --args="--district=MCPS --limit=5"
```

On Windows:
```bash
.\gradlew.bat run --args="--district=MCPS --limit=5"
```

Drop the args entirely to run every registered district with no limit.

### How It Works

1. **Initialization** - Opens the two output CSVs (writing their header row) and launches a visible Chromium browser with anti-detection measures.
2. **Discovery** - For each district in scope, navigates to that district's own school-directory page and extracts every high school listed there (see [Districts](#districts)).
3. **Navigation** - For each discovered school, follows up to 4 levels of drill-down links from its homepage, scored to prefer links to a Google Sheet/Doc/Slides deck/PDF, a short "Clubs"/"Activities"-style nav label, and current-year sources over stale ones - while penalizing links to common irrelevant administrative documents.
4. **Google Sheets / Docs / Slides / PDF handling** - A linked Google Sheet is fetched as a CSV export over plain HTTP and parsed with a proper quote-aware CSV parser; a Google Doc is fetched as a plain-text export; a Google Slides deck is fetched as a PDF export; a linked PDF is downloaded and text-extracted via Apache PDFBox. None of these are rendered as a live web app - Google's own edit views often render text via canvas rather than real page content, which a scraper can't read at all, so these export endpoints are used instead.
5. **Anti-Bot Handling** - Detects a "Verify you are human" wall by checking page title, page text, and every frame for known signal phrases, tries a simple click (button, then checkbox-style elements, across every frame), then falls back to polling every 2 seconds for up to 60 seconds so you can finish verification manually.
6. **Data Extraction** - For HTML/PDF/Doc pages: regex-scans visible text for emails and club/team/society-style names, keeping only clubs matching the environmental/donation-related keyword list (checked against the club's own name, not a same-page/same-row description). For a Google Sheet: each row's club name is picked from whichever cell looks most like an actual name, kept only if that name itself matches an interest keyword. Every email found anywhere goes into a catch-all bucket regardless of club matching, classified by [confidence](#email-confidence).
7. **Output** - The moment a school finishes, its matched clubs and every email found are written straight to the two CSVs and flushed to disk - not held in memory or a database until the very end - so an interrupted run still leaves everything found so far readable on disk.

### Output

- **`school_results.csv`** - one row per matched club: District, School, DistrictConfirmed, Club, ClubEmail, Confidence, SourceUrl
- **`school_all_emails.csv`** - one row per email found: District, School, Email, Confidence (kept separate from the club table since a school can have 100-200+ emails - repeating that list on every club row made the file unusable in a spreadsheet)

Both CSVs contain real scraped personal emails and are gitignored - never commit them. They live in `app/` (wherever you ran `gradlew` from), get overwritten fresh on every run, and don't exist until you've run the tool at least once - see the note at the end of [Quick Start](#quick-start).

## Project Structure

Three `.java` files total - each groups every tightly-related piece together (multiple small classes per file, package-private since nothing here is consumed outside this one package) rather than one class per file, so there's exactly one place to look for each concern:

```
professional_email_getter/
├── app/
│   ├── src/
│   │   ├── main/java/professional_email_getter/
│   │   │   ├── Main.java        # CLI flags + orchestration + writing the two output CSVs (CsvWriters) -
│   │   │   │                    #   start reading here
│   │   │   ├── Models.java      # every plain data type: District, School, ClubMatch, DiscoveryMode,
│   │   │   │                    #   SchoolResult, EmailConfidence, ClassifiedEmail
│   │   │   └── Scraper.java     # DistrictRegistry (seed data - edit here to add a district), SchoolDiscovery
│   │   │                        #   (finds every school on a district's directory page), ContentExtractor
│   │   │                        #   (regex extraction, INTEREST_KEYWORDS - edit here to change what counts as
│   │   │                        #   a match), AntiBotHandler, SchoolScraper (drill-down scoring, DRILLDOWN_DEPTH)
│   │   └── main/resources/      # (no non-code resources needed anymore)
│   └── build.gradle.kts         # Gradle build configuration
├── gradle/
│   ├── libs.versions.toml       # Dependency versions
│   └── wrapper/                 # Gradle wrapper
├── gradlew / gradlew.bat        # Gradle wrapper scripts - use these, not a system-installed Gradle
└── README.md                    # This file
```

There is no subpackage structure and no separate test suite - everything one package, three files. Types are unqualified everywhere (no `Models.District`-style prefixing needed) since Java visibility is package-wide, not file-wide - a package-private class in `Models.java` is just as usable from `Main.java` as if it were in the same file.

**Where to make common changes:**
| I want to... | Edit this |
|---|---|
| Add a new school district | `DistrictRegistry` in `Scraper.java` (see [Adding a New District](#adding-a-new-district)) |
| Change what counts as a "matching" club | `INTEREST_KEYWORDS` on `ContentExtractor` in `Scraper.java` |
| Change how deep it drills from a school's homepage | `DRILLDOWN_DEPTH` on `SchoolScraper` in `Scraper.java` |
| Change CLI flags or add a new one | `Main.java` |
| Change the exported CSV columns | `CsvWriters` in `Main.java` |
| Change a data type's shape (add a field, etc.) | `Models.java` |
| Change how staff vs. student emails are told apart | `ClassifiedEmail`/`EmailConfidence` in `Models.java` |

## Technologies

- **Java 21** - Primary programming language
- **Gradle** - Build automation
- **Playwright** - Browser automation framework (v1.44.0)
- **Apache PDFBox** - Text extraction from linked PDF club lists (v3.0.3)

## Configuration Details

### Slow-Motion Mode
The browser runs with a 300ms delay between actions to avoid detection:
```java
.setSlowMo(300)
```

### User-Agent Spoofing
Custom user-agent string mimics a modern desktop browser (`ContentExtractor.USER_AGENT` in `Scraper.java`).

### Viewport Size
Configured to 1280x720 for realistic desktop browsing experience.

## Troubleshooting

### Anti-Bot Wall Detected
If you encounter a "Verify you are human" message:
- The app tries a Playwright-native click on a button/checkbox first, across every frame
- If that doesn't clear it, the app polls for up to 60 seconds so you can finish verification manually in the browser window
- The script resumes automatically once verification clears (or moves on after the 60-second timeout)

### A district discovered 0 schools
The tool logs a loud warning rather than silently falling back to anything else - it's designed to only ever navigate within a district's own trusted domain, never a search engine. This means a district's directory page structure changed since it was last verified. Compare the live page against the strategy configured for it in `DistrictRegistry` (`Scraper.java`) (see [Districts](#districts) and [Adding a New District](#adding-a-new-district)) and adjust.

### A school's real clubs page isn't being found
This is a best-effort heuristic scraping arbitrary school websites - some noise is expected (see [Notes](#notes)). If a specific school consistently misses its real clubs page, check the console log for which links it actually followed; a common cause is an unrelated PDF or nav link outscoring the real one. `EXCLUDE_LINK_KEYWORDS` and the scoring logic in `SchoolScraper#findDrilldownLink` (`Scraper.java`) are the place to add a fix once you know what's winning incorrectly.

### I don't see `school_results.csv` / `school_all_emails.csv`
They're gitignored build output, not part of the repo, and only get created by actually running the tool - see the note at the end of [Quick Start](#quick-start). Run `.\gradlew.bat run --args="--district=MCPS --limit=3"` and they'll appear in `app/`.

### Slow Performance
See [Performance](#performance-expect-a-long-run) - use `--district`/`--limit` while iterating.

## Development

### Building

```bash
./gradlew build
```

### Creating a Distribution

```bash
./gradlew installDist
```

The executable will be available in `app/build/install/app/bin/`

There's no automated test suite - verification is a live run against a real district (see [Adding a New District](#adding-a-new-district) step 4) since almost everything here is tuned against specific real-world HTML, which a mocked test wouldn't exercise meaningfully.

## License

[Add your license information here]

## Contributing

Adding a new school district is the most useful contribution - see [Adding a New District](#adding-a-new-district) above for the exact steps. For anything else: open an issue describing what you're changing and why before a large PR, since a lot of the scraping logic was tuned against real, specific pages rather than in the abstract - a change that looks like an improvement in isolation can regress a district that was already working.

## Notes

- Always respect website terms of service and robots.txt
- Use appropriate delays to avoid overloading servers
- Consider reaching out directly to schools for permission to scrape
- Some websites may require additional verification steps
- Club-name extraction is a best-effort regex heuristic (matches phrases ending in "Club", "Team", "Society", etc.) — expect some noise and manually verify results before using them
- Email extraction is a generic regex over visible page text, so it will pick up any address on a page, not just staff/professional ones — the [confidence](#email-confidence) column helps, but review `school_results.csv` before acting on it
