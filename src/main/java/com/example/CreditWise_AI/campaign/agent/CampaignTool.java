package com.example.CreditWise_AI.campaign.agent;

enum CampaignTool {
    CHECK_STATUS("check_campaign_status", "Check whether the selected month already has a completed run."),
    CHECK_BIRTHDAYS("check_birthdays", "Count birthdays and eligible birthday email recipients."),
    CHECK_SPENDING("check_spending", "Get the number of customers in each previous-month spending tier."),
    RUN_CAMPAIGN("run_campaign", "Save or refresh the campaign, queue missing campaign emails and issue missing eligible demo vouchers."),
    SEND_BIRTHDAY_EMAILS("send_birthday_emails", "Queue only newly eligible birthday emails."),
    SEND_VOUCHERS("send_vouchers", "Issue eligible vouchers and queue only voucher notification emails.");

    final String apiName;
    final String description;

    CampaignTool(String apiName, String description) {
        this.apiName = apiName;
        this.description = description;
    }
}
