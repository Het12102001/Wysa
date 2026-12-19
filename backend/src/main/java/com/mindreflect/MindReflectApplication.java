package com.mindreflect;

import java.util.TimeZone;
import com.mindreflect.chat.ChatProperties;
import com.mindreflect.insights.AnalysisProperties;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties({ChatProperties.class, AnalysisProperties.class})
public class MindReflectApplication {

    public static void main(String[] args) {
        // PostgreSQL JDBC sends the JVM time zone as a connection startup parameter.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(MindReflectApplication.class, args);
    }
}
