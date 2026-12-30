package com.echohype.lead.management.service;

import com.echohype.lead.management.dto.InstagramLeadDto;
import com.echohype.lead.management.dto.LeadResponseDto;
import com.echohype.lead.management.dto.WebsiteLeadDto;
import com.echohype.lead.management.dto.WhatsAppLeadDto;
import com.echohype.lead.management.entity.Channel;
import com.echohype.lead.management.entity.Lead;
import com.echohype.lead.management.entity.Message;
import com.echohype.lead.management.entity.MessageDirection;
import com.echohype.lead.management.entity.SenderType;
import com.echohype.lead.management.entity.Status;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.exception.LeadNotFoundException;
import com.echohype.lead.management.repository.LeadRepository;
import com.echohype.lead.management.repository.MessageRepository;
import com.echohype.lead.management.repository.UserRepository;
import com.echohype.lead.management.specification.LeadSpecification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class LeadService {

    private final LeadRepository leadRepository;
    private final UserRepository userRepository;
    private final MessageRepository messageRepository;
    private final MetaIntegrationService metaIntegrationService;

    private static final String OWNER_NOT_FOUND = "Form rejected: Business owner '{}' not found.";
    private static final String INSTAGRAM_FALLBACK_NAME = "Instagram User";

    public void updateStatus(Long id, Status status, String loggedInUserName) {
        Lead lead = leadRepository.findById(id)
                .orElseThrow(() -> new LeadNotFoundException(id));
        if (!lead.getUser().getUsername().equals(loggedInUserName)) {
            log.warn("Security Alert: User {} attempted to modify lead {} owned by {}",
                    loggedInUserName, id, lead.getUser().getUsername());
            throw new SecurityException("You do not have permission to modify this lead.");
        }
        lead.setStatus(status);
        leadRepository.save(lead);
    }

    public List<LeadResponseDto> search(Status status, Integer month, String userName) {
        Specification<Lead> filter = Specification
                .allOf(LeadSpecification.hasStatus(status),
                        LeadSpecification.hasMonth(month),
                        LeadSpecification.hasUsername(userName));
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt");
        List<Lead> all = leadRepository.findAll(filter, sort);

        return all.stream().map(this::toDto).toList();
    }

    public void saveLead(WebsiteLeadDto dto, String userName) {
        if (dto == null) {
            return;
        }

        if (dto.getName() == null || dto.getName().trim().isEmpty() ||
                dto.getBiggestChallenge() == null || dto.getBiggestChallenge().trim().isEmpty()) {
            log.error("Form rejected: Missing mandatory Name or Challenge.");
            return;
        }
        String normalizedUserName = userName == null ? "" : userName.trim().toLowerCase(Locale.ROOT);
        User businessOwner = userRepository.findByUsername(normalizedUserName);
        if (businessOwner == null) {
            log.error(OWNER_NOT_FOUND, normalizedUserName);
            return;
        }

        Lead newLead = new Lead();
        newLead.setName(dto.getName());
        newLead.setEmail(dto.getEmail());
        newLead.setPhoneNumber(dto.getPhone());
        newLead.setBusinessName(dto.getBusinessName());
        newLead.setBiggestChallenge(dto.getBiggestChallenge());
        newLead.setChannel(Channel.WEBSITE);
        newLead.setAiPaused(false);
        newLead.setUser(businessOwner);

        leadRepository.save(newLead);
        log.info("Successfully saved new lead: {}", newLead.getName());
    }

    public void saveWhatsappLead(WhatsAppLeadDto dto) {
        if (dto == null || dto.getEntry() == null || dto.getEntry().isEmpty()) {
            return;
        }

        Set<String> seenIds = new HashSet<>();

        for (WhatsAppLeadDto.Entry entry : dto.getEntry()) {
            if (entry == null || entry.getChanges() == null || entry.getChanges().isEmpty()) {
                continue;
            }
            for (WhatsAppLeadDto.Change change : entry.getChanges()) {
                if (change == null || change.getValue() == null) {
                    continue;
                }

                WhatsAppLeadDto.Value value = change.getValue();
                String receivingPhoneNumberId = (value.getMetadata() != null)
                        ? value.getMetadata().getPhoneNumberId()
                        : null;

                if (value.getStatuses() != null && !value.getStatuses().isEmpty()) {
                    logWhatsAppStatuses(entry.getId(), receivingPhoneNumberId, value.getStatuses());
                }

                if (receivingPhoneNumberId == null) {
                    continue;
                }

                User businessOwner = userRepository.findByWhatsappNumberId(receivingPhoneNumberId);
                if (businessOwner == null) {
                    if (value.getMessages() != null && !value.getMessages().isEmpty()
                            || value.getMessageEchoes() != null && !value.getMessageEchoes().isEmpty()) {
                        log.error("Form rejected: Business owner with WA ID '{}' not found.", receivingPhoneNumberId);
                    }
                    continue;
                }

                Map<String, String> contactNamesByWaId = new HashMap<>();
                if (value.getContacts() != null) {
                    for (WhatsAppLeadDto.Contact contact : value.getContacts()) {
                        if (contact != null && contact.getWa_id() != null) {
                            String name = (contact.getProfile() != null && contact.getProfile().getName() != null
                                    && !contact.getProfile().getName().isBlank())
                                    ? contact.getProfile().getName()
                                    : contact.getWa_id();
                            contactNamesByWaId.put(contact.getWa_id(), name);
                        }
                    }
                }

                String field = change.getField();

                if ("messages".equals(field) && value.getMessages() != null) {
                    for (WhatsAppLeadDto.Message msg : value.getMessages()) {
                        if (msg == null) {
                            continue;
                        }
                        if (isDuplicate(msg.getId(), seenIds)) {
                            continue;
                        }
                        String clientPhone = resolveWhatsAppContactId(msg, contactNamesByWaId);
                        if (clientPhone == null || clientPhone.isBlank()) {
                            continue;
                        }
                        String clientName = contactNamesByWaId.getOrDefault(clientPhone, clientPhone);
                        String messageBody = (msg.getText() != null && msg.getText().getBody() != null)
                                ? msg.getText().getBody()
                                : "[" + (msg.getType() != null ? msg.getType() : "unknown") + " message]";

                        handleInboundSocialMessage(
                                businessOwner,
                                Channel.WHATSAPP,
                                clientPhone,
                                clientName,
                                "WhatsApp DM",
                                messageBody,
                                normalizeExternalId(msg.getId())
                        );
                    }
                } else if ("smb_message_echoes".equals(field) && value.getMessageEchoes() != null) {
                    for (WhatsAppLeadDto.Message echo : value.getMessageEchoes()) {
                        if (echo == null) {
                            continue;
                        }
                        if (isDuplicate(echo.getId(), seenIds)) {
                            continue;
                        }
                        String customerPhone = echo.getTo();
                        if (customerPhone == null || customerPhone.isBlank()) {
                            continue;
                        }
                        String replyBody = (echo.getText() != null && echo.getText().getBody() != null)
                                ? echo.getText().getBody()
                                : "[" + (echo.getType() != null ? echo.getType() : "unknown") + " sent]";

                        handleOutboundEcho(
                                businessOwner,
                                Channel.WHATSAPP,
                                customerPhone,
                                replyBody,
                                normalizeExternalId(echo.getId())
                        );
                    }
                }
            }
        }
    }

    public void saveInstagramLead(InstagramLeadDto dto) {
        if (dto == null || dto.getEntry() == null || dto.getEntry().isEmpty()) {
            return;
        }

        Set<String> seenIds = new HashSet<>();

        for (InstagramLeadDto.Entry entry : dto.getEntry()) {
            if (entry == null || entry.getMessaging() == null || entry.getMessaging().isEmpty()) {
                continue;
            }
            for (InstagramLeadDto.Messaging messaging : entry.getMessaging()) {
                if (messaging == null || messaging.getMessage() == null
                        || messaging.getMessage().getText() == null
                        || messaging.getMessage().getText().isBlank()) {
                    log.debug("Skipping Instagram messaging event with missing message or blank text");
                    continue;
                }

                InstagramLeadDto.Message msg = messaging.getMessage();
                if (isDuplicate(msg.getMid(), seenIds)) {
                    continue;
                }

                String senderId = messaging.getSender() != null ? messaging.getSender().getId() : null;
                String recipientId = messaging.getRecipient() != null ? messaging.getRecipient().getId() : null;
                String messageBody = msg.getText();
                String externalMessageId = normalizeExternalId(msg.getMid());

                if (Boolean.TRUE.equals(msg.getIsEcho())) {
                    String businessInstagramId = (entry.getId() != null && !entry.getId().isBlank())
                            ? entry.getId()
                            : senderId;
                    if (businessInstagramId == null || recipientId == null) {
                        continue;
                    }
                    User businessOwner = userRepository.findByInstagramId(businessInstagramId);
                    if (businessOwner == null) {
                        log.error("Could not find a registered user for Instagram Account ID: {}", businessInstagramId);
                        continue;
                    }
                    handleOutboundEcho(businessOwner, Channel.INSTAGRAM, recipientId, messageBody, externalMessageId);
                } else {
                    String businessInstagramId = (entry.getId() != null && !entry.getId().isBlank())
                            ? entry.getId()
                            : recipientId;
                    if (businessInstagramId == null || senderId == null) {
                        continue;
                    }
                    User businessOwner = userRepository.findByInstagramId(businessInstagramId);
                    if (businessOwner == null) {
                        log.error("Could not find a registered user for Instagram Account ID: {}", businessInstagramId);
                        continue;
                    }
                    handleInboundSocialMessage(
                            businessOwner,
                            Channel.INSTAGRAM,
                            senderId,
                            "Instagram User",
                            "Instagram DM",
                            messageBody,
                            externalMessageId
                    );
                }
            }
        }
    }

    private void handleInboundSocialMessage(
            User businessOwner,
            Channel channel,
            String externalContactId,
            String fallbackName,
            String businessChannel,
            String messageBody,
            String externalMessageId) {

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime twoMonthsAgo = now.minusMonths(2);

        Optional<Lead> existingLeadOpt = leadRepository
                .findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                        businessOwner, channel, externalContactId, twoMonthsAgo);

        Lead lead;
        if (existingLeadOpt.isPresent()) {
            lead = existingLeadOpt.get();
            if (channel == Channel.INSTAGRAM && needsInstagramDisplayName(lead.getName())) {
                String displayName = metaIntegrationService.fetchInstagramUserDisplayName(
                        externalContactId, businessOwner.getInstagramAccessToken());
                if (displayName != null && !displayName.isBlank()) {
                    lead.setName(truncateLeadName(displayName));
                } else if (lead.getName() == null || lead.getName().isBlank()) {
                    lead.setName(INSTAGRAM_FALLBACK_NAME);
                }
            }
            lead.setBiggestChallenge(messageBody);
            lead.setLastMessageAt(now);
            lead.setStatus(Status.NEW);
            lead = leadRepository.save(lead);
            log.info("Updated existing lead ID: {} via {}", lead.getId(), businessChannel);
        } else {
            String resolvedName = fallbackName;
            if (channel == Channel.INSTAGRAM) {
                String displayName = metaIntegrationService.fetchInstagramUserDisplayName(
                        externalContactId, businessOwner.getInstagramAccessToken());
                if (displayName != null && !displayName.isBlank()) {
                    resolvedName = truncateLeadName(displayName);
                } else {
                    resolvedName = INSTAGRAM_FALLBACK_NAME;
                }
            }

            Lead newLead = new Lead();
            newLead.setName(resolvedName);
            newLead.setPhoneNumber(externalContactId);
            newLead.setEmail("N/A");
            newLead.setBusinessName(businessChannel);
            newLead.setBiggestChallenge(messageBody);
            newLead.setStatus(Status.NEW);
            newLead.setChannel(channel);
            newLead.setExternalContactId(externalContactId);
            newLead.setLastMessageAt(now);
            newLead.setAiPaused(false);
            newLead.setUser(businessOwner);

            lead = leadRepository.save(newLead);
            log.info("Registered a brand new sales lead via {}", businessChannel);
        }

        Message message = new Message();
        message.setLead(lead);
        message.setContent(messageBody);
        message.setDirection(MessageDirection.INBOUND);
        message.setSenderType(SenderType.CUSTOMER);
        message.setExternalMessageId(externalMessageId);
        messageRepository.save(message);
    }

    private void handleOutboundEcho(
            User businessOwner,
            Channel channel,
            String externalContactId,
            String replyBody,
            String externalMessageId) {

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime twoMonthsAgo = now.minusMonths(2);

        leadRepository
                .findFirstByUserAndChannelAndExternalContactIdAndCreatedAtAfterOrderByCreatedAtDesc(
                        businessOwner, channel, externalContactId, twoMonthsAgo)
                .ifPresent(lead -> {
                    Message message = new Message();
                    message.setLead(lead);
                    message.setContent(replyBody);
                    message.setDirection(MessageDirection.OUTBOUND);
                    message.setSenderType(SenderType.PHONE_APP_ECHO);
                    message.setExternalMessageId(externalMessageId);
                    messageRepository.save(message);

                    lead.setLastMessageAt(now);
                    leadRepository.save(lead);
                    log.info("Saved {} echo reply for lead ID: {}", channel, lead.getId());
                });
    }

    private void logWhatsAppStatuses(
            String wabaId,
            String phoneNumberId,
            List<WhatsAppLeadDto.MessageStatus> statuses) {
        for (WhatsAppLeadDto.MessageStatus status : statuses) {
            if (status == null) {
                continue;
            }
            log.info("WhatsApp status update: wabaId={}, phoneNumberId={}, messageId={}, recipientId={}, status={}",
                    wabaId, phoneNumberId, status.getId(), status.getRecipientId(), status.getStatus());

            boolean isFailed = "failed".equalsIgnoreCase(status.getStatus());
            List<WhatsAppLeadDto.StatusError> errors = status.getErrors();
            if (errors != null && !errors.isEmpty()) {
                for (WhatsAppLeadDto.StatusError error : errors) {
                    if (error == null) {
                        continue;
                    }
                    String details = (error.getErrorData() != null) ? error.getErrorData().getDetails() : null;
                    log.error("WhatsApp delivery error: wabaId={}, phoneNumberId={}, messageId={}, recipientId={}, code={}, title={}, message={}, details={}",
                            wabaId, phoneNumberId, status.getId(), status.getRecipientId(),
                            error.getCode(), error.getTitle(), error.getMessage(), details);
                }
            } else if (isFailed) {
                log.error("WhatsApp message failed without error details: wabaId={}, phoneNumberId={}, messageId={}, recipientId={}",
                        wabaId, phoneNumberId, status.getId(), status.getRecipientId());
            }
        }
    }

    private String resolveWhatsAppContactId(WhatsAppLeadDto.Message msg, Map<String, String> contactNamesByWaId) {
        if (msg.getFrom() != null && contactNamesByWaId.containsKey(msg.getFrom())) {
            return msg.getFrom();
        }
        if (msg.getFrom() != null && !msg.getFrom().isBlank()) {
            return msg.getFrom();
        }
        if (!contactNamesByWaId.isEmpty()) {
            return contactNamesByWaId.keySet().iterator().next();
        }
        return null;
    }

    private boolean needsInstagramDisplayName(String name) {
        return name == null || name.isBlank() || INSTAGRAM_FALLBACK_NAME.equals(name);
    }

    private String truncateLeadName(String name) {
        String trimmed = name.trim();
        return trimmed.length() > 150 ? trimmed.substring(0, 150) : trimmed;
    }

    private boolean isDuplicate(String rawExternalId, Set<String> seenIds) {
        String id = normalizeExternalId(rawExternalId);
        if (id == null) {
            return false;
        }
        if (!seenIds.add(id)) {
            return true;
        }
        return messageRepository.existsByExternalMessageId(id);
    }

    private String normalizeExternalId(String rawId) {
        if (rawId == null || rawId.isBlank()) {
            return null;
        }
        return rawId.trim();
    }

    private LeadResponseDto toDto(Lead lead) {
        LeadResponseDto leadResponseDto = new LeadResponseDto();
        leadResponseDto.setId(lead.getId());
        leadResponseDto.setName(lead.getName());
        leadResponseDto.setEmail(lead.getEmail());
        leadResponseDto.setPhoneNumber(lead.getPhoneNumber());
        leadResponseDto.setBusinessName(lead.getBusinessName());
        leadResponseDto.setBiggestChallenge(lead.getBiggestChallenge());
        leadResponseDto.setStatus(lead.getStatus().name());
        leadResponseDto.setChannel(lead.getChannel() != null ? lead.getChannel().name() : null);
        leadResponseDto.setExternalContactId(lead.getExternalContactId());
        leadResponseDto.setLastMessageAt(lead.getLastMessageAt());
        leadResponseDto.setAiPaused(lead.getAiPaused());
        leadResponseDto.setCreatedAt(lead.getCreatedAt());
        return leadResponseDto;
    }
}
