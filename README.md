# Professional Email Getter

A powerful Java-based web scraper that automatically extracts professional email addresses and club information from high school websites using browser automation.

## Overview

This tool searches for and collects professional email contacts and extracurricular club information from various high schools. It uses headless browser automation to navigate websites, handle anti-bot detection, and extract relevant data efficiently.

## Features

✨ **Key Capabilities:**
- 🤖 Automated browser-based web scraping using Playwright
- 🔍 Multi-school search support with configurable targets
- 🛡️ Anti-bot detection handling with manual verification fallback
- 📧 Professional email extraction from school directories
- 🎯 Extracurricular club and activity data collection
- 🌐 Custom user-agent and viewport simulation for realistic browsing
- ⏱️ Configurable delays to respect server rate limits
- 🧪 Built-in test framework with JUnit Jupiter

## Requirements

- **Java 21** or higher
- **Gradle 8.x** or higher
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

### Running the Application

```bash
./gradlew run
```

On Windows:
```bash
.\gradlew.bat run
```

### Configuration

Edit the `Main.java` file to configure target schools:

```java
String rawSchoolsData = """
Poolesville
Bethesda-Chevy Chase
Winston Churchill
Northwest
""";
```

Simply add or remove school names as needed.

### How It Works

1. **Initialization** - Launches a Chromium browser with anti-detection measures
2. **Search** - Automatically constructs search queries for each school (e.g., "School Name High School club list extracurriculars")
3. **Navigation** - Performs Bing searches to find relevant school information pages
4. **Anti-Bot Handling** - Detects and handles anti-bot walls with manual verification options
5. **Data Extraction** - Parses page content to extract email addresses and club information

## Project Structure

```
professional_email_getter/
├── app/
│   ├── src/
│   │   ├── main/java/professional_email_getter/
│   │   │   └── Main.java              # Main scraper application
│   │   └── test/java/                 # Unit tests
│   ├── build.gradle.kts               # Gradle build configuration
│   └── settings.gradle                # Gradle settings
├── gradle/
│   ├── libs.versions.toml             # Dependency versions
│   └── wrapper/                       # Gradle wrapper
├── gradlew / gradlew.bat              # Gradle wrapper scripts
└── README.md                          # This file
```

## Technologies

- **Java 21** - Primary programming language
- **Gradle** - Build automation
- **Playwright** - Browser automation framework (v1.44.0)
- **JUnit Jupiter** - Testing framework
- **Chromium** - Browser engine for automation

## Configuration Details

### Slow-Motion Mode
The browser runs with a 300ms delay between actions to avoid detection:
```java
.setSlowMo(300)
```

### User-Agent Spoofing
Custom user-agent string mimics a modern desktop browser:
```java
"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36..."
```

### Viewport Size
Configured to 1280x720 for realistic desktop browsing experience.

## Troubleshooting

### Anti-Bot Wall Detected
If you encounter a "Verify you are human" message:
- The application will pause and wait up to 15 seconds
- Manually complete the CAPTCHA or verification in the browser window
- The script will resume automatically once verification is complete

### Slow Performance
- Increase or decrease the `setSlowMo()` value based on your needs
- Adjust `page.waitForTimeout()` values if pages load slowly

## Testing

Run the test suite:

```bash
./gradlew test
```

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

## License

[Add your license information here]

## Contributing

[Add contribution guidelines here]

## Notes

- Always respect website terms of service and robots.txt
- Use appropriate delays to avoid overloading servers
- Consider reaching out directly to schools for permission to scrape
- Some websites may require additional verification steps

