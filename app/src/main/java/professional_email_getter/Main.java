package professional_email_getter;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
public class Main {
    public static void main(String[] args) {
     
        String rawSchoolsData = """
        Poolesville
        Bethesda-Chevy Chase
        Winston Churchill
        Northwest
        """; 
        /* Cordinates
        Top left = (180,323)
        bottom left = (*177,385)
        bot-right = (475,384)
        top-right = (475,321)

        Target-click = (199,350)
        
        */
       
        String[] schools = rawSchoolsData.split("\n");

        try (Playwright playwright = Playwright.create()) {
            // Launch a visible browser with a mild physical pacing delay (Slow-Mo)
            Browser browser = playwright.chromium().launch(
                new BrowserType.LaunchOptions().setHeadless(false).setSlowMo(300)
            );
            
            // Create a custom browser context masquerading as a normal desktop user
            BrowserContext context = browser.newContext(
                new Browser.NewContextOptions()
                    .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                    .setViewportSize(1280, 720)
            );
            
            Page page = context.newPage();

            for (int i = 0; i < schools.length; i++) {
                if (schools[i].trim().isEmpty()) {
                    continue;
                }

                String targetQuery = schools[i].trim();
                if (!targetQuery.toLowerCase().contains("high school")) {
                    targetQuery += " High School";
                }
                String fullSearchPhrase = targetQuery + " club list extracurriculars";



                // URL-Encode the search phrase safely to bypass manual typing entirely
                String encodedPhrase = URLEncoder.encode(fullSearchPhrase, StandardCharsets.UTF_8.toString());
                String targetSearchUrl = "https://www.bing.com/search?q=" + encodedPhrase;

                // Navigate directly to the fully built search results page
                page.navigate(targetSearchUrl); 

                // Give the DOM results 4 seconds to paint completely
                page.waitForTimeout(1000000); 

                // Verify if we got stuck on a bot wall
                if (page.content().contains("Verify you are human") || page.title().contains("Challenge")) {
                    System.out.println("⚠️ Anti-bot wall detected! Please solve it in the browser window manually now...");
                    // Pause execution up to 30 seconds to allow you to click the box manually
                    page.waitForTimeout(15000); 
                }

                System.out.println("Page Title Current State: " + page.title());
                
                // --- PARSING LOGIC STAGE DROPS HERE ---
                // Inside here, your page.querySelectorAll() will now pull the real clean results!
            }
            
            browser.close();
        } catch (Exception e) {
            System.err.println("Runtime automation failure: " + e.getMessage());
        }
    }
}