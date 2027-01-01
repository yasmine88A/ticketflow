package com.ticketflow.notification;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
class SmtpNoticeSender {
    private final boolean test;
    private final String host;
    private final int port;
    private final String user;
    private final String password;
    private final String from;
    private final Session session;

    SmtpNoticeSender(Environment env, @Value("${TICKETFLOW_SMTP_HOST:}") String host,
            @Value("${TICKETFLOW_SMTP_PORT:587}") int port,
            @Value("${TICKETFLOW_SMTP_USER:}") String user, @Value("${TICKETFLOW_SMTP_PASSWORD:}") String password,
            @Value("${TICKETFLOW_SMTP_FROM:}") String from) {
        this.test = env.acceptsProfiles(Profiles.of("mail-test"));
        boolean live = env.acceptsProfiles(Profiles.of("notifications-live & !demo & !mail-test"));
        this.host = (test || live) ? host : "";
        this.port = port;
        this.user = user;
        this.password = password;
        this.from = from;
        if (test && (!"mailpit".equals(host) || port != 1025 || !from.endsWith("@example.test"))) {
            throw new IllegalArgumentException("Le profil de courrier de test doit utiliser Mailpit et une adresse example.test.");
        }
        if (live && enabled() && (user.isBlank() || password.isBlank() || from.isBlank())) {
            throw new IllegalArgumentException("Le serveur SMTP réel requiert un expéditeur et des identifiants.");
        }
        var properties = new Properties();
        properties.setProperty("mail.smtp.connectiontimeout", "2000");
        properties.setProperty("mail.smtp.timeout", "3000");
        properties.setProperty("mail.smtp.writetimeout", "3000");
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(live));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(live));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", Boolean.toString(live));
        properties.setProperty("mail.smtp.auth", Boolean.toString(live));
        session = Session.getInstance(properties);
    }

    boolean test() { return test; }
    boolean enabled() { return !host.isBlank(); }

    boolean send(UUID id, DeliveryStore.Job job, String address) {
        if (test && !address.toLowerCase(Locale.ROOT).endsWith("@example.test")) return false;
        try (var sender = session.getTransport("smtp")) {
            var message = new MimeMessage(session) {
                @Override
                protected void updateMessageID() throws MessagingException {
                    setHeader("Message-ID", "<" + id + "@notification.ticketflow>");
                }
            };
            message.setFrom(new InternetAddress(from, true));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress(address, true));
            message.setSubject("TicketFlow · Réservation n° " + job.bookingId(), StandardCharsets.UTF_8.name());
            message.setText(job.message(), StandardCharsets.UTF_8.name());
            message.saveChanges();
            sender.connect(host, port, test ? null : user, test ? null : password);
            sender.sendMessage(message, message.getAllRecipients());
            return true;
        } catch (MessagingException invalidOrUnavailable) {
            return false;
        }
    }
}
