package com.echohype.lead.management.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class WhatsAppLeadDto {

    private String object;
    private List<Entry> entry;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Entry {
        private String id;
        private List<Change> changes;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Change {
        private String field;
        private Value value;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Value {
        private Metadata metadata;
        private List<Contact> contacts;
        private List<Message> messages;
        private List<MessageStatus> statuses;

        @JsonProperty("message_echoes")
        private List<Message> messageEchoes;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Metadata {
        @JsonProperty("display_phone_number")
        private String displayPhoneNumber;

        @JsonProperty("phone_number_id")
        private String phoneNumberId;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Contact {
        private Profile profile;
        private String wa_id;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Profile {
        private String name;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Message {
        private String id;
        private String from;
        private String to;
        private String type;
        private Text text;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Text {
        private String body;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class MessageStatus {
        private String id;

        @JsonProperty("recipient_id")
        private String recipientId;

        private String status;
        private String timestamp;
        private List<StatusError> errors;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class StatusError {
        private Integer code;
        private String title;
        private String message;

        @JsonProperty("error_data")
        private ErrorData errorData;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ErrorData {
        private String details;
    }

}