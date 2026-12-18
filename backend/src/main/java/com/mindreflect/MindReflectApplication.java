package com.mindreflect;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class MindReflectApplication {

    public static void main(String[] args) {
        // PostgreSQL JDBC sends the JVM time zone as a connection startup parameter.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(MindReflectApplication.class, args);
    }
}
