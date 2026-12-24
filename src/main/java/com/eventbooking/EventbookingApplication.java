package com.eventbooking;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class EventbookingApplication {


	public static void main(String[] args) {
		// Times are stored and sent without a zone (LocalDateTime), as the organizer's local time.
		// So "now" must be on that same clock, whatever the host uses (Docker images default to UTC).
		String zone = System.getenv().getOrDefault("APP_TIMEZONE", "Asia/Kolkata");
		TimeZone.setDefault(TimeZone.getTimeZone(zone));
		SpringApplication.run(EventbookingApplication.class, args);
	}

}
