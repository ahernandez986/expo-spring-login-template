package com.example.archfixtures.listenerwithinterface.alpha;

public record ReceivedNotification(String text) implements ReceivedEvent {
}
