package com.voiceai.contact;

import java.nio.file.Files;
import java.nio.file.Path;

import com.voiceai.contact.hosting.RenderRuntime;
import io.github.cdimascio.dotenv.Dotenv;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.boot.context.properties.EnableConfigurationProperties(com.voiceai.contact.domain.realtime.runtime.VoiceLimits.class)
@SpringBootApplication
public class ContactApplication {

    public static void main(String[] args) {
        // Explicitly load .env and inject explicitly to system properties so Spring resolves ${} placeholders
        try {
            Path backendEnv = Path.of("backend", ".env");
            Dotenv dotenv = Dotenv.configure()
                    .directory(Files.isRegularFile(backendEnv) ? "backend" : ".")
                    .ignoreIfMissing()
                    .load();
            dotenv.entries().forEach(entry -> {
                String val = entry.getValue();
                if (entry.getKey().equals("EMAIL_PASS") && val != null) {
                    val = val.replace(" ", "");
                }
                System.setProperty(entry.getKey(), val);
            });
            dotenv.entries(Dotenv.Filter.DECLARED_IN_ENV_FILE).forEach(entry -> {
                if ("OPENROUTER_API_KEY".equals(entry.getKey()) || "SARVAM_API_KEY".equals(entry.getKey())) {
                    System.setProperty(entry.getKey(), entry.getValue());
                }
            });
        } catch (Exception e) {
            System.err.println("Could not load .env file manually, continuing with system env vars.");
        }
        
        SpringApplication application = new SpringApplication(ContactApplication.class);
        application.addInitializers(new RenderRuntime());
        application.run(args);
    }

}
