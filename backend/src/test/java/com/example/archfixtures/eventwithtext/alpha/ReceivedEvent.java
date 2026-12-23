package com.example.archfixtures.eventwithtext.alpha;

import java.util.UUID;

public record ReceivedEvent(UUID id, String text) {
}
