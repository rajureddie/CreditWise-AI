package com.example.CreditWise_AI.campaign.controller;

import com.example.CreditWise_AI.campaign.service.CampaignPreviewService;
import com.example.CreditWise_AI.campaign.CampaignCalendar;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/campaigns")
public class CampaignPreviewController {
    private final CampaignPreviewService campaigns;

    public CampaignPreviewController(CampaignPreviewService campaigns) {
        this.campaigns = campaigns;
    }

    @GetMapping("/preview")
    public CampaignPreviewService.Preview preview(@RequestParam String month) {
        return campaigns.preview(CampaignCalendar.parseMonth(month));
    }
}
