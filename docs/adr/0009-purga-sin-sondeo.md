# ADR 0009: purga de datos vencidos sin sondeo

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

El login guarda datos con vencimiento: usuarios demo (24 horas), eventos de seguridad (90 días), códigos de login (60 segundos), permisos de reautenticación (5 minutos) y sesiones con sus tokens de renovación (15 días desde el login).

Lo habitual es una tarea programada. Aquí no conviene: Neon da 100 horas de cómputo al mes y solo se suspende tras 5 minutos sin actividad, y Render duerme el servicio a los 15 minutos, así que una tarea interna ni siquiera correría a su hora.

## Decisión

**Vencer y borrar son cosas distintas.** Un dato vencido deja de servir en ese instante, porque cada uso compara su fecha. Borrar la fila es limpieza y puede tardar.

La limpieza aprovecha momentos en que la base ya está despierta:

| Dato | Cuándo se borra |
|---|---|
| Eventos de seguridad con 90 días o más | Igual que los usuarios demo, y también al escribir un evento nuevo |
| Usuarios demo vencidos, con sus datos | Al arrancar y durante una petición, como máximo una vez por hora |
| Códigos y permisos vencidos | Igual que los usuarios demo |
| Sesiones cerradas o vencidas, con todos sus tokens de renovación | Igual que los usuarios demo |
| Usuarios que nunca aceptaron el aviso, desde las 24 horas de crearse | Igual que los usuarios demo |

- No hay tareas programadas, sondeos ni un cron de GitHub Actions que despierte el servicio.
- Las purgas son idempotentes y corren **en un solo hilo en segundo plano**, así que ninguna petición las espera ni falla con ellas. Borran lotes de 100 filas, 10 como máximo por tipo de dato; lo que sobre queda para la siguiente. Si un tipo falla, los demás continúan y el log solo guarda cuál fue y la clase del error.
- **Solo una petición con un token de acceso válido la dispara.** Así, sin un token, nadie despierta la base con ella. Un usuario demo sí la dispara, pero crear el demo ya usó la base, y la pausa de una hora es común a todos. Tampoco la dispara una petición rechazada por no haber aceptado el aviso vigente, que no usa la base.
- La hora sale de un reloj inyectado, para probar los vencimientos sin esperar.
- **Un token de renovación ya rotado se conserva mientras viva su sesión**, no solo hasta que se reemplaza: si se borrara antes, un ladrón que siga renovando no sería detectado cuando la víctima vuelva a abrir la app. Reutilizarlo revoca la sesión, vencido o no.
- Una sesión vencida no aparece entre las activas, aunque su fila todavía exista.
- **Un demo vencido se borra después de sus sesiones**, que vencen a la misma hora. Si a alguna la está usando otra transacción, el demo espera a la siguiente purga. Cerrar una sesión la bloquea y después su evento necesita al usuario; borrar en el orden contrario podría terminar en un interbloqueo.
- Al purgar un usuario demo también se publica `UserDeletedEvent`, para que los demás módulos borren lo suyo ([ADR 0011](0011-borrado-de-cuenta-entre-modulos.md)). No se registra el evento de seguridad "cuenta borrada", porque nadie la borró.
- **Un usuario que nunca aceptó el aviso** no es demo y no tiene versión aceptada. Se borra si tampoco le queda ningún código ni sesión; los vencidos se borran justo antes, en la misma purga. Casi siempre es alguien que no terminó el login, porque el usuario se crea al volver de Google y el aviso se acepta después, en el canje. También puede ser quien entró con un aviso desactualizado y nunca aceptó el nuevo; en ese caso sus eventos se borran con él antes de los 90 días. Si vuelve, empieza con una cuenta nueva. No publica `UserDeletedEvent`: sin aviso aceptado, la API no le dejó crear datos en otros módulos.
- **Esa purga no debe borrar a quien está entrando.** Primero bloquea a los candidatos con `FOR UPDATE SKIP LOCKED` y después, en otra sentencia de la misma transacción, comprueba que sigan sin códigos ni sesiones y borra. Una sola sentencia no basta: podría no ver un código recién insertado y borrarlo en cascada.
- **Bloquea `users` y también `user_identities`.** Un login actualiza primero la identidad y después inserta un código, que necesita al usuario. Si la purga bloquea solo al usuario, cada uno espera al otro y PostgreSQL cancela a uno de los dos, como se comprobó en una prueba. Con ambas filas bloqueadas, la purga omite a quien está entrando, y un login que llega después espera y crea un usuario nuevo.
- **Un código vencido también conserva al usuario**, porque su canje puede seguir en curso. En ese caso raro, el usuario espera a la siguiente purga.

## Alternativas

- **`@Scheduled` en el backend:** mantiene despierto a Neon y no corre con el servicio dormido.
- **Un cron de GitHub Actions:** puntual, pero despierta Render y Neon todos los días, y necesita otra credencial.
- **`pg_cron` en Neon:** solo corre con el cómputo activo, y dejaría una regla fuera del código y de las pruebas.
- **No borrar y solo ocultar:** incumple los plazos de conservación que promete el aviso de privacidad.

## Consecuencias

- Una fila demo vencida puede durar más de lo previsto si nadie usa el servicio ([RA-05](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-05-filas-demo-vencidas-que-tardan-en-borrarse)). Lo mismo pasa con los eventos de 90 días o más. Ninguno se puede usar ni consultar.
- El aviso de privacidad debe describir los plazos sin prometer un borrado al minuto.
- Las tablas necesitan índices por fecha de vencimiento, para que la purga no las recorra completas. La excepción es `users.created_at`: solo entran los correos autorizados y hasta 50 demos, así que recorrer esa tabla cuesta muy poco.

## Cuándo revisarla

Si un plazo legal exige borrar en una fecha exacta, o si el proyecto pasa a una base que no se suspende.
