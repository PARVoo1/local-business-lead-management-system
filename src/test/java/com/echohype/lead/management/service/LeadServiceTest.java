package com.echohype.lead.management.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.echohype.lead.management.dto.InstagramLeadDto;
import com.echohype.lead.management.dto.WebsiteLeadDto;
import com.echohype.lead.management.dto.WhatsAppLeadDto;
import com.echohype.lead.management.entity.Channel;
import com.echohype.lead.management.entity.Lead;
import com.echohype.lead.management.entity.Message;
import com.echohype.lead.management.entity.MessageDirection;
import com.echohype.lead.management.entity.SenderType;
import com.echohype.lead.management.entity.Status;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.repository.LeadRepository;
import com.echohype.lead.management.repository.MessageRepository;
import com.echohype.lead.management.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LeadServiceTest {

    @Mock
    private LeadRepository leadRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private MetaIntegrationService metaIntegrationService;

    @InjectMocks
    private LeadService leadService;

    @Test
    void validPayload_normalizesUsernameAndSetsWebsiteChannel() {
        WebsiteLeadDto dto = new WebsiteLeadDto();
        dto.setName("Rahul Sharma");
        dto.setEmail("rahul@gmail.com");
        dto.setPhone("9876543210");
        dto.setBusinessName("Rahul Stores");
        dto.setBiggestChallenge("Not getting leads from Instagram");

        User mockUser = new User();
        mockUser.setUsername("rahul_stores");
        when(userRepository.findByUsername("rahul_stores")).thenReturn(mockUser);

        leadService.saveLead(dto, "  Rahul_Stores ");

        ArgumentCaptor<Lead> captor = ArgumentCaptor.forClass(Lead.class);
        verify(leadRepository, times(1)).save(captor.capture());

        Lead savedLead = captor.getValue();
        assertThat(savedLead.getName()).isEqualTo("Rahul Sharma");
        assertThat(savedLead.getEmail()).isEqualTo("rahul@gmail.com");
        assertThat(savedLead.getPhoneNumber()).isEqualTo("9876543210");
        assertThat(savedLead.getBusinessName()).isEqualTo("Rahul Stores");
        assertThat(savedLead.getBiggestChallenge()).isEqualTo("Not getting leads from Instagram");
        assertThat(savedLead.getStatus()).isEqualTo(Status.NEW);
        assertThat(savedLead.getChannel()).isEqualTo(Channel.WEBSITE);
        assertThat(savedLead.getAiPaused()).isFalse();
        assertThat(savedLead.getUser().getUsername()).isEqualTo("rahul_stores");
    }

    @Test
    void invalidPayload_missingFields() {
        WebsiteLeadDto dto = new WebsiteLeadDto();
        dto.setName(null);
        dto.setEmail("rahul@gmail.com");
        dto.setPhone("9876543210");
        dto.setBusinessName("Rahul Stores");
        dto.setBiggestChallenge(null);

        leadService.saveLead(dto, "rahul_stores");
        verify(leadRepository, never()).save(any());
    }

    @Test
    void invalidPayload_userNotFound() {
        WebsiteLeadDto dto = new WebsiteLeadDto();
        dto.setName("Rahul Sharma");
        dto.setEmail("rahul@gmail.com");
        dto.setPhone("9876543210");
        dto.setBusinessName("Rahul Stores");
        dto.setBiggestChallenge("Not getting leads from Instagram");
        when(userRepository.findByUsername("wrong_user_typo")).thenReturn(null);

        leadService.saveLead(dto, "wrong_user_typo");

        verify(leadRepository, never()).save(any());
    }

    @Test
    void whatsappWebhook_deduplicatesAndProcessesMultipleMessages() {
        User owner = new User();
        owner.setUsername("bizowner");
        owner.setWhatsappNumberId("pn-123");

        Lead savedLead = new Lead();
        savedLead.setId(42L);
        savedLead.setUser(owner);
        savedLead.setChannel(Channel.WHATSAPP);
        savedLead.setExternalContactId("919876543210");

        when(userRepository.findByWhatsappNumberId("pn-123")).thenReturn(owner);
        when(messageRepository.existsByExternalMessageId("wamid.dup")).thenReturn(true);
        when(messageRepository.existsByExternalMessageId("wamid.new1")).thenReturn(false);
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.WHATSAPP), eq("919876543210"), any(LocalDateTime.class)))
                .thenReturn(Optional.empty());
        when(leadRepository.save(any(Lead.class))).thenReturn(savedLead);

        WhatsAppLeadDto.Message dupMsg = waMessage("wamid.dup", "919876543210", null, "Duplicate");
        WhatsAppLeadDto.Message newMsg = waMessage("wamid.new1", "919876543210", null, "Hello CRM");
        WhatsAppLeadDto.Message inBatchDup = waMessage("wamid.new1", "919876543210", null, "Hello CRM again");

        WhatsAppLeadDto dto = buildWaDto("pn-123", "messages", "919876543210", "Priya",
                List.of(dupMsg, newMsg, inBatchDup), null);

        leadService.saveWhatsappLead(dto);

        ArgumentCaptor<Message> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository, times(1)).save(msgCaptor.capture());
        Message savedMsg = msgCaptor.getValue();
        assertThat(savedMsg.getExternalMessageId()).isEqualTo("wamid.new1");
        assertThat(savedMsg.getContent()).isEqualTo("Hello CRM");
        assertThat(savedMsg.getDirection()).isEqualTo(MessageDirection.INBOUND);
        assertThat(savedMsg.getSenderType()).isEqualTo(SenderType.CUSTOMER);
    }

    @Test
    void whatsappEcho_savesOutboundPhoneAppEcho() {
        User owner = new User();
        owner.setUsername("bizowner");
        owner.setWhatsappNumberId("pn-123");

        Lead existing = new Lead();
        existing.setId(55L);
        existing.setUser(owner);
        existing.setChannel(Channel.WHATSAPP);
        existing.setExternalContactId("919876543210");

        when(userRepository.findByWhatsappNumberId("pn-123")).thenReturn(owner);
        when(messageRepository.existsByExternalMessageId("wamid.echo1")).thenReturn(false);
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.WHATSAPP), eq("919876543210"), any(LocalDateTime.class)))
                .thenReturn(Optional.of(existing));

        WhatsAppLeadDto.Message echo = waMessage("wamid.echo1", null, "919876543210", "Calling you shortly");
        WhatsAppLeadDto dto = buildWaDto("pn-123", "smb_message_echoes", null, null, null, List.of(echo));

        leadService.saveWhatsappLead(dto);

        ArgumentCaptor<Message> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository, times(1)).save(msgCaptor.capture());
        Message savedMsg = msgCaptor.getValue();
        assertThat(savedMsg.getDirection()).isEqualTo(MessageDirection.OUTBOUND);
        assertThat(savedMsg.getSenderType()).isEqualTo(SenderType.PHONE_APP_ECHO);
        assertThat(savedMsg.getExternalMessageId()).isEqualTo("wamid.echo1");
        assertThat(savedMsg.getContent()).isEqualTo("Calling you shortly");
        assertThat(existing.getLastMessageAt()).isNotNull();
    }

    @Test
    void whatsappStatusWebhook_failedStatusWithErrors_logsInfoAndErrorWithoutSavingLead() {
        Logger logger = (Logger) LoggerFactory.getLogger(LeadService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            WhatsAppLeadDto.ErrorData errorData = new WhatsAppLeadDto.ErrorData();
            errorData.setDetails("Message failed to send because more than 24 hours have passed");

            WhatsAppLeadDto.StatusError statusError = new WhatsAppLeadDto.StatusError();
            statusError.setCode(131047);
            statusError.setTitle("Re-engagement message");
            statusError.setMessage("Re-engagement message");
            statusError.setErrorData(errorData);

            WhatsAppLeadDto.MessageStatus failedStatus = new WhatsAppLeadDto.MessageStatus();
            failedStatus.setId("wamid.failed1");
            failedStatus.setRecipientId("919876543210");
            failedStatus.setStatus("failed");
            failedStatus.setErrors(List.of(statusError));

            WhatsAppLeadDto.Metadata metadata = new WhatsAppLeadDto.Metadata();
            metadata.setPhoneNumberId("pn-123");

            WhatsAppLeadDto.Value value = new WhatsAppLeadDto.Value();
            value.setMetadata(metadata);
            value.setStatuses(List.of(failedStatus));

            WhatsAppLeadDto.Change change = new WhatsAppLeadDto.Change();
            change.setField("messages");
            change.setValue(value);

            WhatsAppLeadDto.Entry entry = new WhatsAppLeadDto.Entry();
            entry.setId("waba-555");
            entry.setChanges(List.of(change));

            WhatsAppLeadDto dto = new WhatsAppLeadDto();
            dto.setObject("whatsapp_business_account");
            dto.setEntry(List.of(entry));

            leadService.saveWhatsappLead(dto);

            verify(leadRepository, never()).save(any());
            verify(messageRepository, never()).save(any());

            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.INFO);
                assertThat(event.getFormattedMessage())
                        .contains("wabaId=waba-555")
                        .contains("phoneNumberId=pn-123")
                        .contains("messageId=wamid.failed1")
                        .contains("recipientId=919876543210")
                        .contains("status=failed");
            });

            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage())
                        .contains("code=131047")
                        .contains("title=Re-engagement message")
                        .contains("message=Re-engagement message")
                        .contains("details=Message failed to send because more than 24 hours have passed");
            });
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void instagramWebhook_inboundAndEchoAndDeduplication() {
        User owner = new User();
        owner.setUsername("igbiz");
        owner.setInstagramId("ig-owner-1");

        Lead existingLead = new Lead();
        existingLead.setId(99L);
        existingLead.setUser(owner);
        existingLead.setChannel(Channel.INSTAGRAM);
        existingLead.setExternalContactId("ig-cust-1");

        when(userRepository.findByInstagramId("ig-owner-1")).thenReturn(owner);
        when(messageRepository.existsByExternalMessageId("mid.inbound")).thenReturn(false);
        when(messageRepository.existsByExternalMessageId("mid.dup")).thenReturn(true);
        when(messageRepository.existsByExternalMessageId("mid.echo")).thenReturn(false);
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.INSTAGRAM), eq("ig-cust-1"), any(LocalDateTime.class)))
                .thenReturn(Optional.of(existingLead));
        when(leadRepository.save(any(Lead.class))).thenAnswer(inv -> inv.getArgument(0));

        InstagramLeadDto.Messaging inbound = igMessaging("ig-cust-1", "ig-owner-1", "mid.inbound", false, "Price?");
        InstagramLeadDto.Messaging duplicate = igMessaging("ig-cust-1", "ig-owner-1", "mid.dup", false, "Old dup");
        InstagramLeadDto.Messaging echo = igMessaging("ig-owner-1", "ig-cust-1", "mid.echo", true, "Sent DM from app");

        InstagramLeadDto.Entry entry = new InstagramLeadDto.Entry();
        entry.setId("ig-owner-1");
        entry.setMessaging(List.of(inbound, duplicate, echo));

        InstagramLeadDto dto = new InstagramLeadDto();
        dto.setObject("instagram");
        dto.setEntry(List.of(entry));

        leadService.saveInstagramLead(dto);

        ArgumentCaptor<Message> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository, times(2)).save(msgCaptor.capture());

        List<Message> saved = msgCaptor.getAllValues();
        assertThat(saved.get(0).getExternalMessageId()).isEqualTo("mid.inbound");
        assertThat(saved.get(0).getDirection()).isEqualTo(MessageDirection.INBOUND);
        assertThat(saved.get(0).getSenderType()).isEqualTo(SenderType.CUSTOMER);

        assertThat(saved.get(1).getExternalMessageId()).isEqualTo("mid.echo");
        assertThat(saved.get(1).getDirection()).isEqualTo(MessageDirection.OUTBOUND);
        assertThat(saved.get(1).getSenderType()).isEqualTo(SenderType.PHONE_APP_ECHO);
    }

    @Test
    void instagramWebhook_newLead_usesFetchedDisplayNameAndFallsBackWhenNull() {
        User owner = new User();
        owner.setUsername("igbiz");
        owner.setInstagramId("ig-owner-1");
        owner.setInstagramAccessToken("ig-token-1");

        when(userRepository.findByInstagramId("ig-owner-1")).thenReturn(owner);
        when(messageRepository.existsByExternalMessageId("mid.name1")).thenReturn(false);
        when(messageRepository.existsByExternalMessageId("mid.fail1")).thenReturn(false);
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.INSTAGRAM), eq("ig-cust-a"), any(LocalDateTime.class)))
                .thenReturn(Optional.empty());
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.INSTAGRAM), eq("ig-cust-b"), any(LocalDateTime.class)))
                .thenReturn(Optional.empty());
        when(metaIntegrationService.fetchInstagramUserDisplayName("ig-cust-a", "ig-token-1"))
                .thenReturn("Priya Sharma (@priya_designs)");
        when(metaIntegrationService.fetchInstagramUserDisplayName("ig-cust-b", "ig-token-1"))
                .thenReturn(null);
        when(leadRepository.save(any(Lead.class))).thenAnswer(inv -> inv.getArgument(0));

        InstagramLeadDto.Entry entry = new InstagramLeadDto.Entry();
        entry.setId("ig-owner-1");
        entry.setMessaging(List.of(
                igMessaging("ig-cust-a", "ig-owner-1", "mid.name1", false, "Hi!"),
                igMessaging("ig-cust-b", "ig-owner-1", "mid.fail1", false, "Hello!")
        ));
        InstagramLeadDto dto = new InstagramLeadDto();
        dto.setObject("instagram");
        dto.setEntry(List.of(entry));

        leadService.saveInstagramLead(dto);

        ArgumentCaptor<Lead> leadCaptor = ArgumentCaptor.forClass(Lead.class);
        verify(leadRepository, times(2)).save(leadCaptor.capture());
        List<Lead> leads = leadCaptor.getAllValues();
        assertThat(leads.get(0).getName()).isEqualTo("Priya Sharma (@priya_designs)");
        assertThat(leads.get(1).getName()).isEqualTo("Instagram User");
    }

    @Test
    void instagramWebhook_existingLeadWithFallbackOrRealName() {
        User owner = new User();
        owner.setUsername("igbiz");
        owner.setInstagramId("ig-owner-1");
        owner.setInstagramAccessToken("ig-token-1");

        Lead fallbackLead = new Lead();
        fallbackLead.setId(1L);
        fallbackLead.setName("Instagram User");
        fallbackLead.setUser(owner);
        fallbackLead.setChannel(Channel.INSTAGRAM);
        fallbackLead.setExternalContactId("ig-fallback");

        Lead namedLead = new Lead();
        namedLead.setId(2L);
        namedLead.setName("Rahul Verma (@rahulv)");
        namedLead.setUser(owner);
        namedLead.setChannel(Channel.INSTAGRAM);
        namedLead.setExternalContactId("ig-named");

        when(userRepository.findByInstagramId("ig-owner-1")).thenReturn(owner);
        when(messageRepository.existsByExternalMessageId("mid.up1")).thenReturn(false);
        when(messageRepository.existsByExternalMessageId("mid.keep1")).thenReturn(false);
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.INSTAGRAM), eq("ig-fallback"), any(LocalDateTime.class)))
                .thenReturn(Optional.of(fallbackLead));
        when(leadRepository.findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                eq(owner), eq(Channel.INSTAGRAM), eq("ig-named"), any(LocalDateTime.class)))
                .thenReturn(Optional.of(namedLead));
        when(metaIntegrationService.fetchInstagramUserDisplayName("ig-fallback", "ig-token-1"))
                .thenReturn("@new_handle");
        when(leadRepository.save(any(Lead.class))).thenAnswer(inv -> inv.getArgument(0));

        InstagramLeadDto.Entry entry = new InstagramLeadDto.Entry();
        entry.setId("ig-owner-1");
        entry.setMessaging(List.of(
                igMessaging("ig-fallback", "ig-owner-1", "mid.up1", false, "Following up"),
                igMessaging("ig-named", "ig-owner-1", "mid.keep1", false, "Thanks!")
        ));
        InstagramLeadDto dto = new InstagramLeadDto();
        dto.setObject("instagram");
        dto.setEntry(List.of(entry));

        leadService.saveInstagramLead(dto);

        assertThat(fallbackLead.getName()).isEqualTo("@new_handle");
        assertThat(namedLead.getName()).isEqualTo("Rahul Verma (@rahulv)");
        verify(metaIntegrationService, times(1)).fetchInstagramUserDisplayName("ig-fallback", "ig-token-1");
        verify(metaIntegrationService, never()).fetchInstagramUserDisplayName("ig-named", "ig-token-1");
    }

    private WhatsAppLeadDto.Message waMessage(String id, String from, String to, String body) {
        WhatsAppLeadDto.Text text = new WhatsAppLeadDto.Text();
        text.setBody(body);
        WhatsAppLeadDto.Message msg = new WhatsAppLeadDto.Message();
        msg.setId(id);
        msg.setFrom(from);
        msg.setTo(to);
        msg.setType("text");
        msg.setText(text);
        return msg;
    }

    private WhatsAppLeadDto buildWaDto(
            String phoneNumberId,
            String field,
            String waId,
            String profileName,
            List<WhatsAppLeadDto.Message> messages,
            List<WhatsAppLeadDto.Message> echoes) {
        WhatsAppLeadDto.Metadata metadata = new WhatsAppLeadDto.Metadata();
        metadata.setPhoneNumberId(phoneNumberId);

        WhatsAppLeadDto.Value value = new WhatsAppLeadDto.Value();
        value.setMetadata(metadata);
        value.setMessages(messages);
        value.setMessageEchoes(echoes);
        if (waId != null) {
            WhatsAppLeadDto.Profile profile = new WhatsAppLeadDto.Profile();
            profile.setName(profileName);
            WhatsAppLeadDto.Contact contact = new WhatsAppLeadDto.Contact();
            contact.setWa_id(waId);
            contact.setProfile(profile);
            value.setContacts(List.of(contact));
        }

        WhatsAppLeadDto.Change change = new WhatsAppLeadDto.Change();
        change.setField(field);
        change.setValue(value);

        WhatsAppLeadDto.Entry entry = new WhatsAppLeadDto.Entry();
        entry.setChanges(List.of(change));

        WhatsAppLeadDto dto = new WhatsAppLeadDto();
        dto.setObject("whatsapp_business_account");
        dto.setEntry(List.of(entry));
        return dto;
    }

    private InstagramLeadDto.Messaging igMessaging(String senderId, String recipientId, String mid, Boolean isEcho, String text) {
        InstagramLeadDto.Sender sender = new InstagramLeadDto.Sender();
        sender.setId(senderId);

        InstagramLeadDto.Recipient recipient = new InstagramLeadDto.Recipient();
        recipient.setId(recipientId);

        InstagramLeadDto.Message message = new InstagramLeadDto.Message();
        message.setMid(mid);
        message.setIsEcho(isEcho);
        message.setText(text);

        InstagramLeadDto.Messaging messaging = new InstagramLeadDto.Messaging();
        messaging.setSender(sender);
        messaging.setRecipient(recipient);
        messaging.setMessage(message);
        return messaging;
    }
}
