# ADR 0011: borrado de cuenta entre módulos

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

Borrar la cuenta elimina los datos del usuario de forma definitiva. En la plantilla todos están en tablas de `auth`, pero cada app guardará los suyos en otros módulos, y cada módulo es dueño de sus tablas ([ADR 0001](0001-monolito-modular.md)): `auth` no puede borrarlas con SQL ni conocerlas.

## Decisión

**Dentro de `auth`, una sola transacción.** Con un permiso de reautenticación válido ([ADR 0006](0006-reautenticacion.md)) se borran el usuario, sus identidades, sesiones, tokens de renovación, códigos y eventos. Las llaves foráneas de `auth` borran en cascada desde `users`.

**El orden de los bloqueos importa.** Antes de borrar al usuario se bloquean todas sus sesiones, su identidad y sus códigos, en ese orden. Cerrar una sesión, terminar un login y canjear un código bloquean primero una de esas filas y después necesitan al usuario. Borrarlo antes terminaría en un interbloqueo. La identidad va antes que los códigos para que ningún login agregue otro mientras tanto.

**Hacia los demás módulos, un evento.** En esa misma transacción se publica `UserDeletedEvent`, solo con el UUID del usuario. Cada módulo lo escucha y borra lo suyo.

- El outbox guarda una entrega por cada módulo que escucha. Si uno falla, su entrega se retoma al arrancar.
- Cada borrado es idempotente, porque un evento puede llegar dos veces.
- Las tablas de otros módulos guardan el UUID del usuario **sin llave foránea** hacia `users`, para no atar sus esquemas. Cada módulo que guarde datos personales debe incluir su borrado y una prueba en la misma tarea que crea la tabla.
- En la plantilla nadie escucha todavía, así que el outbox no guarda nada. Una prueba comprueba que el evento se publica.

**Lo que queda.** Un evento de seguridad "cuenta borrada", con `user_id`, sesión y dispositivo nulos, durante 90 días. Solo dice que se borró una cuenta y cuándo, no cuál.

**Efecto inmediato.** El usuario entra a la lista de revocación ([ADR 0008](0008-revocacion-en-memoria.md)), así que sus tokens dejan de servir en la siguiente petición. El caso de uso es idempotente: repetirlo encuentra la sesión cerrada y no cambia nada ni deja otro evento, también tras un reinicio. Por HTTP, si se pierde la respuesta y la app reintenta, el token ya está revocado y recibe un **401 sin efectos**. La app borra su sesión y regresa a la bienvenida, como con cualquier sesión cerrada.

## Alternativas

- **Cascada desde `users` en todas las tablas:** una transacción y ningún rastro pendiente, pero une los esquemas de todos los módulos con `auth` y omite la lógica de cada uno. Es la opción más sencilla y la primera que se retomaría si los eventos dieran problemas.
- **`auth` llama a la API de cada módulo:** borrado inmediato, pero `auth` dependería de todos ellos y todos dependen de `auth`: un ciclo que las pruebas de arquitectura rechazan.
- **Marcar la cuenta como borrada y limpiar después:** permite arrepentirse, pero conserva datos personales que el usuario pidió eliminar.

## Consecuencias

- Los datos de otros módulos pueden tardar un momento en borrarse, o hasta el siguiente arranque si un módulo falla. Mientras tanto, solo podría leerlos un token de esa cuenta que siga vigente tras un reinicio ([RA-02](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-02-un-token-revocado-puede-servir-tras-un-reinicio)).
- Mientras una entrega siga pendiente, el outbox conserva el UUID de la cuenta borrada. Se elimina al terminar.
- Una escritura en curso, o ese mismo token tras un reinicio, podría guardar una fila después del borrado y dejarla huérfana. Comprobar que el usuario existe no basta si el borrado ocurre al mismo tiempo. La app que cree la primera de esas tablas debe resolverlo, con un bloqueo o con una limpieza de filas huérfanas, y probarlo.
- Los respaldos de Neon conservan los datos hasta que vencen. El aviso de privacidad lo explica.
- Si la misma persona vuelve a entrar con Google, empieza con una cuenta nueva y vacía.

## Cuándo revisarla

Al crear la primera tabla con datos personales fuera de `auth`.
