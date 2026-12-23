# ADR 0012: índices de las tablas de `auth`

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

La migración `V3__auth.sql` crea las tablas del login. Cada índice relevante se justifica con su `EXPLAIN ANALYZE`, y el [ADR 0009](0009-purga-sin-sondeo.md) pide índices por fecha para que la purga no recorra tablas completas. PostgreSQL [no indexa por su cuenta](https://www.postgresql.org/docs/18/ddl-constraints.html) las columnas de una llave foránea, así que un borrado en cascada puede recorrer la tabla hija una vez por cada fila borrada.

## Decisión

Medido en PostgreSQL 18.7 local, con datos inventados: 20,000 usuarios, 40,000 sesiones, 600,000 tokens de renovación y 320,000 eventos. Es mucho más de lo que estas apps esperan, a propósito, para ver la diferencia. Cada consulta se midió con los datos ya en memoria.

| Índice | Consulta | Sin índice | Con índice |
|---|---|---|---|
| `refresh_tokens (session_id)` | Borrar 100 sesiones con sus tokens | 9,665 ms | 64 ms |
| `security_events (occurred_at)` | Buscar eventos de más de 90 días | 146.4 ms | 0.6 ms |
| `security_events (user_id, occurred_at DESC)` | Eventos de un usuario, del más nuevo al más viejo | 48.1 ms | 0.3 ms |
| `user_identities (user_id)` | Borrar 20 usuarios | 79.9 ms | 28.8 ms |
| `sessions (user_id)` | Sesiones activas de un usuario | 7.9 ms | 0.1 ms |
| `sessions (revoked_at)`, parcial | Buscar 100 sesiones cerradas | 7.5 ms | 0.1 ms |
| `sessions (expires_at)` | Buscar 100 sesiones vencidas | 6.1 ms | 0.2 ms |
| `users (expires_at)`, parcial | Buscar demos vencidos | 3.3 ms | 0.1 ms |
| `login_codes (expires_at)` | Buscar códigos vencidos, con 100 filas | 0.06 ms | 0.06 ms, no lo usa |

El caso más claro, borrar 100 sesiones:

```text
Sin índice
 Trigger for constraint refresh_tokens_session_id_fkey: time=9635.362 calls=100
 Execution Time: 9665.122 ms
Con índice
 Trigger for constraint refresh_tokens_session_id_fkey: time=39.025 calls=100
 Execution Time: 64.008 ms
```

**Tablas de vida corta** (`login_codes`, `reauthentication_requests` y `reauthentication_permissions`). Solo se indexa su vencimiento. Con pocas filas PostgreSQL no usa ese índice, como muestra la última fila; se conserva por si la purga se atrasa y la tabla crece. Sus llaves foráneas **no** se indexan: recorrer una tabla tan pequeña costó menos de 0.1 ms por fila borrada.

**`refresh_tokens (expires_at)` no se indexa.** Un token rotado vive tanto como su sesión y se borra con ella, nunca por su propia fecha.

**Un índice que es una regla.** `refresh_tokens_one_active_per_session_idx`, único y solo sobre los tokens `ACTIVE`, no se agregó por velocidad: impide que dos renovaciones simultáneas dejen dos tokens útiles.

## Alternativas

- **Indexar todas las llaves foráneas:** es la recomendación general, pero en las tablas de vida corta son seis índices que se escriben en cada login y casi nunca se leen.
- **No indexar hasta tener volumen:** con pocos usuarios nada sería lento, pero la cascada crece con el producto de sesiones y tokens, y se notaría dentro de la petición que dispara la purga.

## Consecuencias

- Cada escritura mantiene más índices. Los tokens y los eventos son lo que más se escribe, con pocas filas por persona.
- Al rotar, el token anterior debe guardarse como `ROTATED` **antes** de insertar el nuevo. Si Hibernate envía primero el `INSERT`, la base lo rechaza.
- Los tiempos son de una computadora local, no de Neon. Importa la proporción, no la cifra.

## Cuándo revisarla

Si una tabla de vida corta llega a miles de filas, o si aparece una consulta que ninguno de estos índices cubre.
