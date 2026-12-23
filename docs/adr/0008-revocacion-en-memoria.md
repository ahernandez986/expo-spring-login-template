# ADR 0008: revocación inmediata con una lista en memoria

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

Un JWT vale hasta que vence. Al cerrar una sesión desde la pantalla Seguridad, el token de acceso de ese teléfono seguiría sirviendo hasta 15 minutos. El usuario espera que "cerrar" surta efecto en ese momento.

Consultar la base en cada petición lo resolvería, pero agrega una consulta a todo y mantiene despierto a Neon.

## Decisión

La base es la fuente de verdad de las sesiones y los tokens de renovación. Además, el backend guarda en memoria los identificadores de **sesiones y usuarios revocados hace poco**, y revisa esa lista en cada petición después de validar el JWT.

- Se agrega al cerrar una o varias sesiones, detectar reúso, borrar la cuenta o rechazar una renovación porque el correo ya no está autorizado.
- Se agrega después de confirmar la transacción. Si la transacción se deshace, no se revoca nada. Si se pierde la respuesta de la base y no se sabe si confirmó, sí se agrega: es preferible rechazar 16 minutos una sesión que quizá siga abierta.
- **Cada entrada dura 16 minutos.** Un token vive 15 minutos y se acepta con 30 segundos de tolerancia ([ADR 0005](0005-llaves-es256-y-rotacion.md)). Con una lista de 15 minutos exactos, un token recién emitido volvería a servir durante esos 30 segundos.
- Solo guarda UUID. No tiene un tamaño máximo que expulse entradas, porque expulsar una revocación la anularía. Su tamaño lo limita la cantidad de revocaciones en 16 minutos.
- La renovación siempre consulta la base, así que una sesión revocada nunca obtiene tokens nuevos.
- **Las rutas de sesiones también comprueban en la base que la sesión actual siga abierta.** Tras un reinicio, un token robado de una sesión cerrada podría cerrar las legítimas. Esas rutas ya consultan la base, así que cuesta poco. Si la sesión está cerrada, responden 401 y la agregan otra vez a la lista. Cerrar la sesión propia no lo necesita: solo la afecta a ella.

## Alternativas

- **Consultar la sesión en cada petición:** exacto incluso tras un reinicio, a cambio de una consulta por petición y de más horas de Neon.
- **Tokens de acceso más cortos:** reduce la ventana, pero multiplica las renovaciones, que sí escriben en la base.
- **No hacer nada y esperar los 15 minutos:** es lo habitual con JWT, pero la pantalla Seguridad prometería algo que no cumple.
- **Cargar al arrancar las sesiones revocadas en los últimos 16 minutos:** reduce la ventana tras un reinicio. No cubre cuentas borradas, porque ya no tienen filas, ni dos instancias a la vez durante un despliegue. Cuando Render duerme el servicio han pasado 15 minutos sin peticiones, así que casi todos los tokens ya vencieron. Queda como mejora si la ventana llega a importar.
- **Redis:** otro servicio que pagar y vigilar, sin necesidad con una sola instancia.

## Consecuencias

- Revisar la lista no cuesta red ni base.
- Tras un reinicio la lista está vacía, y durante un despliegue la versión nueva no conoce lo que revocó la anterior. Un token revocado puede servir hasta 15 minutos y 30 segundos. Se acepta como [RA-02](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-02-un-token-revocado-puede-servir-tras-un-reinicio).
- **Quitar un correo de la lista autorizada no corta el acceso al instante.** La lista es una variable de entorno: cambiarla reinicia el servicio, y el cambio se nota en la siguiente renovación. El último token puede servir esos mismos 15 minutos y 30 segundos.
- Solo funciona con una instancia.

## Cuándo revisarla

Si hay más de una instancia, o si una acción de la app resulta demasiado delicada para esa ventana. Esa acción puede consultar la base por su cuenta, sin cambiar el resto.
