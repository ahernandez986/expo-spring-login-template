package com.example.starter.auth;

import java.util.UUID;

/**
 * The user no longer exists, so every module must delete what it keeps about them. It can arrive
 * twice (docs/adr/0011-borrado-de-cuenta-entre-modulos.md).
 */
public record UserDeletedEvent(UUID userId) {
}
