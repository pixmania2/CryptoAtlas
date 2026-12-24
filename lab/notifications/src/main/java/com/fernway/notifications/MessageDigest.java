package com.fernway.notifications;

/** A digest of messages, as in a daily summary email. Shares its name with the JDK class and nothing else. */
public final class MessageDigest {

    private final String title;

    private MessageDigest(String title) {
        this.title = title;
    }

    public static MessageDigest getInstance(String title) {
        return new MessageDigest(title);
    }

    public String title() {
        return title;
    }
}
