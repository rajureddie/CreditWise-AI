package com.example.CreditWise_AI.campaign.service;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.CampaignAgent;
import java.time.YearMonth;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CampaignScheduler {
    private final CampaignAgent campaigns;
    private final CampaignDeliveryService delivery;
    private final CampaignCalendar calendar;

    public CampaignScheduler(CampaignAgent campaigns, CampaignDeliveryService delivery, CampaignCalendar calendar) {
        this.campaigns = campaigns;
        this.delivery = delivery;
        this.calendar = calendar;
    }

    @Scheduled(cron = "${creditwise.campaign.cron}", zone = "${creditwise.campaign.zone}")
    public void runMonthly() {
        campaigns.run(YearMonth.from(calendar.today()));
    }

    @Scheduled(fixedDelayString = "${creditwise.campaign.inbox-delay-ms}")
    public void deliverQueuedMessages() {
        delivery.deliverQueuedMessages();
    }
}
