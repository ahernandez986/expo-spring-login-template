# Instrucciones para agentes

<!-- Agrega aquí qué hace la app y dónde está su especificación. -->

La forma de trabajar está en `CONTRIBUTING.md` y las decisiones en `docs/adr/`. Léelas antes de planear; aquí no se copian.

## Cómo trabajar

- Un pull request por tarea, con commits convencionales pequeños. Una persona lo aprueba y lo fusiona.
- Ninguna tarea termina sin pruebas que pasen. Di qué cambió, qué se probó y qué falta.
- No debilites una prueba ni un control de seguridad para que algo pase. Si estorba, propón un ADR.
- Si un cambio toca accesos, tokens o datos personales, actualiza `docs/threat-model.md`.

## Datos y secretos

- Nunca agregues claves, tokens, correos ni otros datos reales: usa ejemplos inventados. Ejecuta gitleaks antes de cada push.
- No leas `.env` ni pidas que alguien pegue un secreto. La llave de firma se crea fuera de la sesión.
- No escribas en logs tokens, correos ni textos de las personas. Los eventos entre módulos llevan solo identificadores.
- No cambies nada en Render, Neon, Google o GitHub sin permiso.

## Código

- Código y commits en inglés; la app en español.
- El dominio no depende de Spring ni de la base. Los módulos solo usan la API pública de otros.
- `api/openapi.yaml` es la fuente de verdad: cámbialo primero y regenera el cliente.
- La base cambia solo con Flyway, sin editar una migración ya aplicada.
- Toda consulta de datos personales filtra por el usuario autenticado, con su ataque en `IsolationTests`.
- Nunca cambies el prefijo de los tokens de renovación con la app en uso.
