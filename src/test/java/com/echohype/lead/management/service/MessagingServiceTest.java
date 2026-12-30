package com.echohype.lead.management.service;

import com.echohype.lead.management.dto.MessageResponseDto;
import com.echohype.lead.management.dto.ReplyRequestDto;
import com.echohype.lead.management.entity.Channel;
import com.echohype.lead.management.entity.Lead;
import com.echohype.lead.management.entity.Message;
import com.echohype.lead.management.entity.MessageDirection;
import com.echohype.lead.management.entity.SenderType;
import com.echohype.lead.management.entity.Status;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.exception.LeadNotFoundException;
import com.echohype.lead.management.exception.MetaApiException;
import com.echohype.lead.management.repository.LeadRepository;
import com.echohype.lead.management.repository.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(MockitoExtension.class)
class MessagingServiceTest {

    @Mock
    private LeadRepository leadRepository;

    @Mock
    private MessageRepository messageRepository;

    private MockRestServiceServer mockServer;
    private MessagingService messagingService;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        messagingService = new MessagingService(leadRepository, messageRepository, builder.build(), new ObjectMapper());
        ReflectionTestUtils.setField(messagingService, "apiVersion", "v27.0");
    }

    @Test
    void whatsappTextReply_routesWithBearerHeaderAndUpdatesLeadStatus() {
        User owner = buildOwner("owner", "pn-111", "wa-secret-token", null, null);
        owner.setWhatsappWabaId("waba-999");
        Lead lead = buildLead(1L, owner, Channel.WHATSAPP, "919999999999", Status.NEW);

        when(leadRepository.findById(1L)).thenReturn(Optional.of(lead));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            m.setId(101L);
            return m;
        });

        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/pn-111/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer wa-secret-token"))
                .andExpect(jsonPath("$.messaging_product").value("whatsapp"))
                .andExpect(jsonPath("$.messaging_account_id").value("waba-999"))
                .andExpect(jsonPath("$.to").value("919999999999"))
                .andExpect(jsonPath("$.type").value("text"))
                .andExpect(jsonPath("$.text.body").value("Hi there!"))
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.out1\"}]}", MediaType.APPLICATION_JSON));

        ReplyRequestDto req = new ReplyRequestDto();
        req.setText("Hi there!");
        MessageResponseDto res = messagingService.replyToLead(1L, req, "owner");

        assertThat(res.getExternalMessageId()).isEqualTo("wamid.out1");
        assertThat(res.getDirection()).isEqualTo(MessageDirection.OUTBOUND.name());
        assertThat(res.getSenderType()).isEqualTo(SenderType.DASHBOARD_HUMAN.name());
        assertThat(res.getContent()).isEqualTo("Hi there!");
        assertThat(lead.getStatus()).isEqualTo(Status.CONTACTED);
        assertThat(lead.getLastMessageAt()).isNotNull();
        mockServer.verify();
    }

    @Test
    void whatsappTemplateReply_sendsTemplatePayloadWithDefaultLanguage() {
        User owner = buildOwner("owner", "pn-111", "wa-secret-token", null, null);
        owner.setWhatsappWabaId("waba-888");
        Lead lead = buildLead(2L, owner, Channel.WHATSAPP, "919999999999", Status.NEW);

        when(leadRepository.findById(2L)).thenReturn(Optional.of(lead));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/pn-111/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.messaging_account_id").value("waba-888"))
                .andExpect(jsonPath("$.type").value("template"))
                .andExpect(jsonPath("$.template.name").value("welcome_followup"))
                .andExpect(jsonPath("$.template.language.code").value("en_US"))
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.tpl1\"}]}", MediaType.APPLICATION_JSON));

        ReplyRequestDto req = new ReplyRequestDto();
        req.setTemplateName("welcome_followup");
        MessageResponseDto res = messagingService.replyToLead(2L, req, "owner");

        assertThat(res.getExternalMessageId()).isEqualTo("wamid.tpl1");
        assertThat(res.getContent()).isEqualTo("[Template: welcome_followup]");
        mockServer.verify();
    }

    @Test
    void whatsappTextReply_omitsMessagingAccountIdWhenWabaIdBlank() {
        User owner = buildOwner("owner", "pn-111", "wa-secret-token", null, null);
        owner.setWhatsappWabaId("   ");
        Lead lead = buildLead(11L, owner, Channel.WHATSAPP, "919999999999", Status.NEW);

        when(leadRepository.findById(11L)).thenReturn(Optional.of(lead));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/pn-111/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.messaging_account_id").doesNotExist())
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.out2\"}]}", MediaType.APPLICATION_JSON));

        ReplyRequestDto req = new ReplyRequestDto();
        req.setText("Hello!");
        MessageResponseDto res = messagingService.replyToLead(11L, req, "owner");

        assertThat(res.getExternalMessageId()).isEqualTo("wamid.out2");
        mockServer.verify();
    }

    @Test
    void instagramReply_routesToInstagramEndpointWithBearerHeader() {
        User owner = buildOwner("owner", null, null, "ig-222", "ig-secret-token");
        Lead lead = buildLead(3L, owner, Channel.INSTAGRAM, "ig-cust-777", Status.NEW);

        when(leadRepository.findById(3L)).thenReturn(Optional.of(lead));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/ig-222/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer ig-secret-token"))
                .andExpect(jsonPath("$.recipient.id").value("ig-cust-777"))
                .andExpect(jsonPath("$.message.text").value("Thanks for reaching out!"))
                .andRespond(withSuccess("{\"message_id\":\"mid.out1\"}", MediaType.APPLICATION_JSON));

        ReplyRequestDto req = new ReplyRequestDto();
        req.setText("Thanks for reaching out!");
        MessageResponseDto res = messagingService.replyToLead(3L, req, "owner");

        assertThat(res.getExternalMessageId()).isEqualTo("mid.out1");
        assertThat(res.getDirection()).isEqualTo("OUTBOUND");
        assertThat(res.getSenderType()).isEqualTo("DASHBOARD_HUMAN");
        assertThat(lead.getStatus()).isEqualTo(Status.CONTACTED);
        mockServer.verify();
    }

    @Test
    void meta24HourWindowError_parsedIntoBadRequestMetaApiException() {
        User owner = buildOwner("owner", "pn-111", "wa-secret-token", null, null);
        Lead lead = buildLead(4L, owner, Channel.WHATSAPP, "919999999999", Status.NEW);
        when(leadRepository.findById(4L)).thenReturn(Optional.of(lead));

        String errorJson = "{\"error\":{\"message\":\"Re-engagement message\",\"code\":131047}}";
        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/pn-111/messages"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(errorJson));

        ReplyRequestDto req = new ReplyRequestDto();
        req.setText("Checking in!");

        assertThatThrownBy(() -> messagingService.replyToLead(4L, req, "owner"))
                .isInstanceOf(MetaApiException.class)
                .satisfies(ex -> {
                    MetaApiException mae = (MetaApiException) ex;
                    assertThat(mae.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(mae.getMetaErrorCode()).isEqualTo(131047);
                    assertThat(mae.getMessage()).contains("24-hour");
                });
        verify(messageRepository, never()).save(any());
    }

    @Test
    void ownershipAndChannelChecks_enforced() {
        User owner = buildOwner("owner", "pn-111", "wa-token", null, null);
        Lead websiteLead = buildLead(5L, owner, Channel.WEBSITE, null, Status.NEW);

        when(leadRepository.findById(5L)).thenReturn(Optional.of(websiteLead));
        when(leadRepository.findById(999L)).thenReturn(Optional.empty());

        ReplyRequestDto req = new ReplyRequestDto();
        req.setText("Hi");

        assertThatThrownBy(() -> messagingService.getMessagesForLead(5L, "attacker"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> messagingService.getMessagesForLead(999L, "owner"))
                .isInstanceOf(LeadNotFoundException.class);
        assertThatThrownBy(() -> messagingService.replyToLead(5L, req, "owner"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("WhatsApp and Instagram");
    }

    @Test
    void getMessagesForLead_returnsOrderedDtos() {
        User owner = buildOwner("owner", "pn-111", "wa-token", null, null);
        Lead lead = buildLead(6L, owner, Channel.WHATSAPP, "919999999999", Status.CONTACTED);
        Message m = new Message();
        m.setId(10L);
        m.setLead(lead);
        m.setContent("Hello");
        m.setDirection(MessageDirection.INBOUND);
        m.setSenderType(SenderType.CUSTOMER);
        m.setExternalMessageId("wamid.1");

        when(leadRepository.findById(6L)).thenReturn(Optional.of(lead));
        when(messageRepository.findByLeadIdOrderByCreatedAtAsc(6L)).thenReturn(List.of(m));

        List<MessageResponseDto> result = messagingService.getMessagesForLead(6L, "owner");
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getLeadId()).isEqualTo(6L);
        assertThat(result.get(0).getContent()).isEqualTo("Hello");
    }

    private User buildOwner(String username, String waNumId, String waToken, String igId, String igToken) {
        User u = new User();
        u.setUsername(username);
        u.setWhatsappNumberId(waNumId);
        u.setWhatsappAccessToken(waToken);
        u.setInstagramId(igId);
        u.setInstagramAccessToken(igToken);
        return u;
    }

    private Lead buildLead(Long id, User owner, Channel channel, String contactId, Status status) {
        Lead l = new Lead();
        l.setId(id);
        l.setUser(owner);
        l.setChannel(channel);
        l.setExternalContactId(contactId);
        l.setStatus(status);
        return l;
    }
}
