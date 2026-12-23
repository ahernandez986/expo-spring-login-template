package com.example.outboxprobe;

import java.util.UUID;

/** Technical event that only exists in tests. */
public record ProbeEvent(UUID id) {
}
