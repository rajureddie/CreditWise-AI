package com.example.CreditWise_AI.campaign.service;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import com.example.CreditWise_AI.campaign.agent.BirthdayEmailAgent;
import com.example.CreditWise_AI.campaign.agent.VoucherAgent;
import java.time.YearMonth;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CampaignScheduler {
    private final BirthdayEmailAgent emailAgent;
    private final VoucherAgent voucherAgent;
    private final CampaignDeliveryService delivery;
    private final CampaignCalendar calendar;

    public CampaignScheduler(BirthdayEmailAgent emailAgent, VoucherAgent voucherAgent,
                             CampaignDeliveryService delivery, CampaignCalendar calendar) {
        this.emailAgent = emailAgent;
        this.voucherAgent = voucherAgent;
        this.delivery = delivery;
        this.calendar = calendar;
    }

    @Scheduled(cron = "${creditwise.campaign.cron}", zone = "${creditwise.campaign.zone}")
    public void runMonthlyEmail() {
        emailAgent.run(YearMonth.from(calendar.today()));
    }

    @Scheduled(cron = "${creditwise.campaign.cron}", zone = "${creditwise.campaign.zone}")
    public void runMonthlyVouchers() {
        voucherAgent.run(YearMonth.from(calendar.today()));
    }

    @Scheduled(fixedDelayString = "${creditwise.campaign.inbox-delay-ms}")
    public void deliverQueuedMessages() {
        delivery.deliverQueuedMessages();
    }
}
