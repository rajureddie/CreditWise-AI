package com.example.CreditWise_AI.campaign.service;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import javax.net.ssl.SSLHandshakeException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CampaignDeliveryService {
    private static final int PAGE_SIZE = 15;
    private static final int DELIVERY_BATCH_SIZE = 25;
    private static final Duration SEND_STATUS_WINDOW = Duration.ofMinutes(2);
    private final JdbcClient sql;
    private final CampaignCalendar calendar;
    private final JavaMailSender mailSender;
    private final boolean gmailDelivery;
    private final String senderAddress;

    public CampaignDeliveryService(JdbcClient sql, CampaignCalendar calendar, JavaMailSender mailSender,
                                   @Value("${creditwise.mail.mode:test}") String mode,
                                   @Value("${spring.mail.username:}") String username,
                                   @Value("${spring.mail.password:}") String password) {
        this.sql = sql;
        this.calendar = calendar;
        this.mailSender = mailSender;
        this.gmailDelivery = switch (mode.strip().toLowerCase(Locale.ROOT)) {
            case "test" -> false;
            case "gmail" -> {
                if (username.isBlank() || password.isBlank()) {
                    throw new IllegalStateException("Gmail delivery requires GMAIL_USERNAME and GMAIL_APP_PASSWORD.");
                }
                if (!password.matches("[A-Za-z0-9]{16}")) {
                    throw new IllegalStateException("GMAIL_APP_PASSWORD must be a 16-character Google App Password without spaces.");
                }
                try {
                    var address = new InternetAddress(username, true);
                    address.validate();
                    if (!username.equals(address.getAddress())) {
                        throw new AddressException();
                    }
                } catch (AddressException exception) {
                    throw new IllegalStateException("GMAIL_USERNAME must be the sender's full email address.");
                }
                yield true;
            }
            default -> throw new IllegalArgumentException("CREDITWISE_MAIL_MODE must be 'test' or 'gmail'.");
        };
        this.senderAddress = gmailDelivery ? username.strip() : "";
    }

    public void deliverQueuedMessages() {
        if (!gmailDelivery) {
            sql.sql("""
                    update campaign_mail set delivered_at = ?, delivery_state = 'SIMULATED'
                    where delivered_at is null and delivery_state is null
                    """)
                    .param(Instant.now().toEpochMilli()).update();
            return;
        }

        var queued = sql.sql("""
                select id, recipient, subject, message_body from campaign_mail
                where delivered_at is null and delivery_state is null order by id limit ?
                """).param(DELIVERY_BATCH_SIZE)
                .query((row, index) -> new QueuedMessage(row.getLong("id"), row.getString("recipient"),
                        row.getString("subject"), row.getString("message_body")))
                .list();
        for (var queuedMessage : queued) {
            sendQueuedMessage(queuedMessage);
        }
    }

    private void sendQueuedMessage(QueuedMessage queued) {
        int claimed = sql.sql("""
                update campaign_mail set delivery_state = 'SENDING', delivery_attempted_at = ?
                where id = ? and delivered_at is null and delivery_state is null
                """).params(Instant.now().toEpochMilli(), queued.id()).update();
        if (claimed == 0) {
            return;
        }

        var message = new SimpleMailMessage();
        message.setFrom(senderAddress);
        message.setTo(queued.recipient());
        message.setSubject(queued.subject());
        message.setText(queued.body());
        try {
            mailSender.send(message);
        } catch (MailException failure) {
            if (recipientRejected(failure)) {
                updateState(queued.id(), "REJECTED");
                return;
            }
            // An indeterminate SMTP outcome must not be resent automatically.
            updateState(queued.id(), failedBeforeSending(failure) ? null : "UNCONFIRMED");
            throw failure;
        }

        sql.sql("""
                update campaign_mail set delivered_at = ?, delivery_state = 'SMTP_ACCEPTED'
                where id = ? and delivery_state = 'SENDING'
                """).params(Instant.now().toEpochMilli(), queued.id()).update();
    }

    private boolean recipientRejected(MailException failure) {
        if (failure instanceof MailSendException sendFailure) {
            for (Exception messageFailure : sendFailure.getMessageExceptions()) {
                if (messageFailure instanceof SendFailedException rejected
                        && rejected.getInvalidAddresses() != null && rejected.getInvalidAddresses().length > 0
                        && (rejected.getValidSentAddresses() == null || rejected.getValidSentAddresses().length == 0)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean failedBeforeSending(MailException failure) {
        if (failure instanceof MailAuthenticationException) {
            return true;
        }
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof UnknownHostException || cause instanceof SSLHandshakeException) {
                return true;
            }
        }
        return false;
    }

    private void updateState(long id, String state) {
        sql.sql("update campaign_mail set delivery_state = ? where id = ? and delivery_state = 'SENDING'")
                .param(1, state, java.sql.Types.VARCHAR).param(2, id).update();
    }

    public Inbox inbox(int page) {
        Instant staleBefore = sendingCutoff();
        var rows = sql.sql("""
                select id, campaign_month, message_kind, recipient, subject, message_body,
                       delivered_at, delivery_state, delivery_attempted_at
                from campaign_mail order by id desc limit ? offset ?
                """).params(PAGE_SIZE + 1, (long) PAGE_SIZE * page)
                .query((row, index) -> {
                    long delivered = row.getLong("delivered_at");
                    Instant deliveredAt = row.wasNull() ? null : Instant.ofEpochMilli(delivered);
                    String state = deliveryState(row.getString("delivery_state"), deliveredAt != null,
                            row.getLong("delivery_attempted_at"), staleBefore);
                    return new Message(row.getLong("id"), row.getString("campaign_month"),
                            row.getString("message_kind"), row.getString("recipient"), row.getString("subject"),
                            row.getString("message_body"), deliveredAt, state);
                }).list();
        var result = page(rows);
        return new Inbox(result.rows(), result.hasMore(), deliveryMode());
    }

    public Map<String, Long> deliveryCounts(YearMonth month) {
        return deliveryCountsByKind(month).values().stream().flatMap(counts -> counts.entrySet().stream())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Long::sum));
    }

    public Map<String, Map<String, Long>> deliveryCountsByKind(YearMonth month) {
        Instant staleBefore = sendingCutoff();
        var states = sql.sql("""
                select message_kind, delivery_state, delivered_at, delivery_attempted_at
                from campaign_mail where campaign_month = ?
                """).param(month.toString()).query((row, index) -> Map.entry(row.getString("message_kind"),
                deliveryState(row.getString("delivery_state"), row.getObject("delivered_at") != null,
                        row.getLong("delivery_attempted_at"), staleBefore))).list();
        return states.stream().collect(Collectors.groupingBy(Map.Entry::getKey,
                Collectors.groupingBy(Map.Entry::getValue, Collectors.counting())));
    }

    public static Instant sendingCutoff() {
        return Instant.now().minus(SEND_STATUS_WINDOW);
    }

    private String deliveryState(String state, boolean delivered, long attemptedAt, Instant staleBefore) {
        if (state == null) return delivered ? "RECORDED" : "QUEUED";
        return "SENDING".equals(state) && Instant.ofEpochMilli(attemptedAt).isBefore(staleBefore) ? "UNCONFIRMED" : state;
    }

    public String deliveryMode() {
        return gmailDelivery ? "GMAIL" : "TEST";
    }

    public Page<Voucher> vouchers(int page) {
        LocalDate today = calendar.today();
        var rows = sql.sql("""
                select v.id, v.campaign_month, c.customer_reference, c.name, v.code, v.amount, v.expires_on, v.redeemed_at
                from campaign_vouchers v join customers c on c.id = v.customer_id
                order by v.campaign_month desc, v.id desc limit ? offset ?
                """).params(PAGE_SIZE + 1, (long) PAGE_SIZE * page).query((row, index) -> mapVoucher(row, today)).list();
        return page(rows);
    }

    public Voucher reviewRedemption(String code) {
        LocalDate today = calendar.today();
        var voucher = sql.sql("""
                select v.id, v.campaign_month, c.customer_reference, c.name, v.code, v.amount, v.expires_on, v.redeemed_at
                from campaign_vouchers v join customers c on c.id = v.customer_id where v.code = ?
                """).param(code.strip().toUpperCase(Locale.ROOT)).query((row, index) -> mapVoucher(row, today)).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Voucher code not found."));
        if (!"ACTIVE".equals(voucher.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This voucher is " + voucher.status().toLowerCase(Locale.ROOT) + ".");
        }
        return voucher;
    }

    private Voucher mapVoucher(ResultSet row, LocalDate today) throws SQLException {
        LocalDate expiresOn = row.getDate("expires_on").toLocalDate();
        boolean redeemed = row.getObject("redeemed_at") != null;
        String status = redeemed ? "REDEEMED" : today.isBefore(expiresOn) ? "ACTIVE" : "EXPIRED";
        return new Voucher(row.getLong("id"), row.getString("campaign_month"), row.getString("customer_reference"),
                row.getString("name"), row.getString("code"), row.getBigDecimal("amount"), expiresOn, status);
    }

    public void redeem(long id) {
        int changed = sql.sql("""
                update campaign_vouchers set redeemed_at = ?
                where id = ? and redeemed_at is null and expires_on > ?
                """).params(Instant.now().toEpochMilli(), id, calendar.today()).update();
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This voucher is unavailable. Refresh the voucher list.");
        }
    }

    private <T> Page<T> page(List<T> rows) {
        return new Page<>(rows.subList(0, Math.min(rows.size(), PAGE_SIZE)), rows.size() > PAGE_SIZE);
    }

    public record Page<T>(List<T> rows, boolean hasMore) {}
    public record Inbox(List<Message> rows, boolean hasMore, String deliveryMode) {}
    private record QueuedMessage(long id, String recipient, String subject, String body) {}
    public record Message(long id, String campaignMonth, String kind, String recipient, String subject, String body,
                          Instant deliveredAt, String deliveryStatus) {}
    public record Voucher(long id, String campaignMonth, String customerReference, String name, String code,
                          BigDecimal amount, LocalDate expiresOn, String status) {}
}
