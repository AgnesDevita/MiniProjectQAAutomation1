package org.example;

import org.openqa.selenium.*;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.List;

public class Main {
    private static final String BASE_URL = "https://www.perplexity.ai/";
    private static final String PROMPT = "What is the Schrodinger Cat?";
    private static final Path OUT_DIR = Paths.get("out");

    public static void main(String[] args) throws Exception {
        Files.createDirectories(OUT_DIR.resolve("screenshots"));

        ChromeOptions opt = new ChromeOptions();
        opt.addArguments(
                "--start-maximized",
                "--lang=en-US",
                "--disable-blink-features=AutomationControlled",
                "--disable-gpu",
                "--incognito"         // incognito (pilih ini)
                //,"--guest"          // atau guest (jika mau lebih “bersih”), jangan dua-duanya
        );

        WebDriver driver = new ChromeDriver(opt);
        WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(120));

        try {
            driver.get(BASE_URL);

            // best-effort: dismiss consent
            try {
                for (By by : List.of(
                        By.xpath("//button[contains(.,'Accept') or contains(.,'Agree') or contains(.,'Allow')]"),
                        By.cssSelector("button[aria-label*='accept' i], button[aria-label*='agree' i]")
                )) {
                    for (WebElement b : driver.findElements(by)) {
                        if (b.isDisplayed() && b.isEnabled()) { b.click(); throw new RuntimeException("done"); }
                    }
                }
            } catch (Exception ignored) {}

            // Find an input that can receive the prompt (textarea/contenteditable/input)
            WebElement chat = wait.until(d -> {
                for (By by : List.of(
                        By.cssSelector("textarea"),
                        By.cssSelector("div[contenteditable='true']"),
                        By.xpath("(//textarea | //div[@contenteditable='true'] | //input)[last()]")
                )) {
                    List<WebElement> els = d.findElements(by);
                    for (WebElement e : els) {
                        try {
                            if (e.isDisplayed() && e.getRect().getHeight() > 0) return e;
                        } catch (StaleElementReferenceException ignore) {}
                    }
                }
                return null;
            });

            ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'})", chat);
            chat.click();
            take(driver, "screenshots/01-open.png");

            // Send prompt + Enter (works for both textarea and contenteditable)
            chat.sendKeys(PROMPT);
            chat.sendKeys(Keys.ENTER);

            // --- STREAM-AWARE WAIT ---
            // 1) Wait for page text to grow beyond a baseline
            int baseline = getVisibleText(driver).length();
            wait.until(pageTextLengthExceeds(baseline + 200)); // grows at least 200 chars

            // 2) Then wait for it to "stabilize" (no significant growth for ~3 seconds)
            wait.until(pageTextStabilized(3000, 100)); // 3s stable within 100 chars

            // Try to capture the most likely answer node; fallback to whole body
            WebElement answer = findLikelyAnswer(driver);
            String answerText = (answer != null) ? safeText(answer) : getVisibleText(driver);

            take(driver, "screenshots/02-answer.png");
            Files.writeString(
                    OUT_DIR.resolve("response.txt"),
                    "PROMPT: " + PROMPT + System.lineSeparator() +
                            "----- RESPONSE START -----" + System.lineSeparator() +
                            answerText.trim() + System.lineSeparator() +
                            "------ RESPONSE END ------" + System.lineSeparator(),
                    StandardCharsets.UTF_8
            );

            System.out.println("✅ Selesai. Cek folder: " + OUT_DIR.toAbsolutePath());
        } finally {
            driver.quit();
        }
    }

    private static WebElement findLikelyAnswer(WebDriver d) {
        // Prefer the last “article” or markdown/prose-like block on the page
        for (By by : List.of(
                By.cssSelector("article"),
                By.cssSelector("div[class*='prose' i]"),
                By.cssSelector("div[role='article']"),
                By.xpath("//div[.//p or .//span][string-length(normalize-space()) > 0]")
        )) {
            List<WebElement> list = d.findElements(by);
            for (int i = list.size() - 1; i >= 0; i--) {
                try {
                    WebElement el = list.get(i);
                    if (el.isDisplayed() && safeText(el).trim().length() > 120) return el;
                } catch (StaleElementReferenceException ignored) {}
            }
        }
        return null;
    }

    private static String getVisibleText(WebDriver d) {
        try {
            return (String) ((JavascriptExecutor) d).executeScript(
                    "return document.body && document.body.innerText ? document.body.innerText : '';");
        } catch (Exception e) {
            return "";
        }
    }

    private static String safeText(WebElement el) {
        try { return el.getText(); } catch (Exception e) { return ""; }
    }

    private static ExpectedCondition<Boolean> pageTextLengthExceeds(int minLen) {
        return driver -> {
            String t = getVisibleText(driver);
            return t != null && t.length() > minLen;
        };
    }

    private static ExpectedCondition<Boolean> pageTextStabilized(long stableMillis, int deltaTolerance) {
        return driver -> {
            long start = System.currentTimeMillis();
            int last = getVisibleText(driver).length();
            while (System.currentTimeMillis() - start < stableMillis) {
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                int now = getVisibleText(driver).length();
                if (Math.abs(now - last) > deltaTolerance) {
                    // text still growing; reset window
                    start = System.currentTimeMillis();
                    last = now;
                }
            }
            return true;
        };
    }

    private static void take(WebDriver d, String relPath) {
        try {
            Path p = OUT_DIR.resolve(relPath);
            Files.createDirectories(p.getParent());
            byte[] bytes = ((TakesScreenshot) d).getScreenshotAs(OutputType.BYTES);
            Files.write(p, bytes);
        } catch (Exception ignored) {}
    }
}
