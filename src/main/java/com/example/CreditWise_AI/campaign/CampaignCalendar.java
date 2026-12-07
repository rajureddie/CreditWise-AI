package com.example.CreditWise_AI.campaign;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class CampaignCalendar {
    private final ZoneId zone;

    public CampaignCalendar(@Value("${creditwise.campaign.zone}") String zone) {
        this.zone = ZoneId.of(zone);
    }

    public LocalDate today() {
        return LocalDate.now(zone);
    }

    public static YearMonth parseMonth(String month) {
        if (!month.matches("[1-9][0-9]{3}-[0-9]{2}") || month.compareTo("1000-02") < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a campaign month in YYYY-MM format.");
        }
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid campaign month.");
        }
    }
}
