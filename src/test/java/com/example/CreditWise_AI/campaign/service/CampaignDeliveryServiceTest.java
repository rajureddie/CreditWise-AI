package com.example.CreditWise_AI.campaign.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.CreditWise_AI.campaign.CampaignCalendar;
import jakarta.mail.Address;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class CampaignDeliveryServiceTest {
    private static final String VALID_APP_PASSWORD = "testpassword1234";
    private JdbcClient sql;
    private JavaMailSender mailSender;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:campaign-mail-" + System.nanoTime()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        sql = JdbcClient.create(dataSource);
        sql.sql("""
                create table campaign_mail (
                    id bigint auto_increment primary key,
                    recipient varchar(254) not null,
                    subject varchar(160) not null,
                    message_body text not null,
                    delivered_at bigint,
                    delivery_state varchar(24),
                    delivery_attempted_at bigint
                )
                """).update();
        sql.sql("""
                insert into campaign_mail (recipient, subject, message_body)
                values ('customer@example.com', 'Campaign update', 'Hello from CreditWise')
                """).update();
        mailSender = mock(JavaMailSender.class);
    }

    @Test
    void testModeMarksMessagesDeliveredWithoutSendingEmail() {
        delivery("test", "", "").deliverQueuedMessages();

        assertEquals(1, deliveredCount());
        assertEquals("SIMULATED", deliveryState(1));
        verifyNoInteractions(mailSender);
    }

    @Test
    void gmailModeSendsMessageBeforeMarkingItDelivered() {
        delivery("gmail", "sender@gmail.com", VALID_APP_PASSWORD).deliverQueuedMessages();

        var message = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(message.capture());
        assertEquals("sender@gmail.com", message.getValue().getFrom());
        assertArrayEquals(new String[]{"customer@example.com"}, message.getValue().getTo());
        assertEquals("Campaign update", message.getValue().getSubject());
        assertEquals("Hello from CreditWise", message.getValue().getText());
        assertEquals(1, deliveredCount());
        assertEquals("SMTP_ACCEPTED", deliveryState(1));
    }

    @Test
    void gmailModeRequiresAccountAndAppPassword() {
        assertThrows(IllegalStateException.class, () -> delivery("gmail", "", ""));
        assertThrows(IllegalStateException.class, () -> delivery("gmail", "sender@gmail.com", "invalid-password-setting"));
        assertThrows(IllegalStateException.class, () -> delivery("gmail", "invalid-address", VALID_APP_PASSWORD));
    }

    @Test
    void ambiguousGmailFailureDoesNotResendAnEmailThatMayHaveBeenAccepted() {
        doThrow(new MailSendException("SMTP unavailable")).when(mailSender).send(any(SimpleMailMessage.class));
        var service = delivery("gmail", "sender@gmail.com", VALID_APP_PASSWORD);
        assertThrows(MailSendException.class, service::deliverQueuedMessages);
        service.deliverQueuedMessages();
        verify(mailSender).send(any(SimpleMailMessage.class));
        assertEquals("UNCONFIRMED", deliveryState(1));
        assertEquals(0, deliveredCount());
    }

    @Test
    void gmailAuthenticationFailureLeavesTheMessageQueued() {
        doThrow(new MailAuthenticationException("SMTP sign-in failed")).when(mailSender).send(any(SimpleMailMessage.class));
        assertThrows(MailAuthenticationException.class,
                () -> delivery("gmail", "sender@gmail.com", VALID_APP_PASSWORD).deliverQueuedMessages());
        assertNull(deliveryState(1));
    }

    @Test
    void gmailRecipientRejectionDoesNotBlockTheRestOfTheQueue() throws Exception {
        sql.sql("""
                insert into campaign_mail (recipient, subject, message_body)
                values ('second@example.com', 'Another update', 'Another message')
                """).update();
        var rejected = new SendFailedException("Rejected", null, null, null,
                new Address[]{new InternetAddress("customer@example.com")});
        doThrow(new MailSendException(Map.of("first", rejected))).doNothing().when(mailSender).send(any(SimpleMailMessage.class));
        delivery("gmail", "sender@gmail.com", VALID_APP_PASSWORD).deliverQueuedMessages();
        assertEquals("REJECTED", deliveryState(1));
        assertEquals("SMTP_ACCEPTED", deliveryState(2));
    }

    @Test
    void simultaneousWorkersSendAQueuedMessageOnlyOnce() throws Exception {
        var sending = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            sending.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("The concurrent check timed out.");
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));
        var worker = delivery("gmail", "sender@gmail.com", VALID_APP_PASSWORD);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(worker::deliverQueuedMessages);
            if (!sending.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("The queued email was never claimed.");
            worker.deliverQueuedMessages();
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        verify(mailSender).send(any(SimpleMailMessage.class));
        assertEquals("SMTP_ACCEPTED", deliveryState(1));
    }

    private CampaignDeliveryService delivery(String mode, String username, String password) {
        return new CampaignDeliveryService(sql, new CampaignCalendar("UTC"), mailSender, mode, username, password);
    }

    private int deliveredCount() {
        return sql.sql("select count(*) from campaign_mail where delivered_at is not null")
                .query(Integer.class).single();
    }

    private String deliveryState(long id) {
        return sql.sql("select delivery_state from campaign_mail where id = ?")
                .param(id).query((row, index) -> row.getString(1)).list().get(0);
    }
}
