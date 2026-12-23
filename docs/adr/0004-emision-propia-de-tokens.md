# ADR 0004: emisión propia de tokens con Spring Security

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

La app necesita saber quién es el usuario y mantener su sesión. Solo se entra con Google, el backend maneja el login, el token de acceso es un JWT de 15 minutos y el de renovación rota en cada uso.

Falta decidir quién emite esos tokens. Un token de Google prueba la identidad ante Google, pero no sirve como sesión de esta API: no se puede revocar desde aquí, no lleva la versión aceptada del aviso y el demo no tiene cuenta de Google.

## Decisión

El backend completa el login con Google y después emite **sus propios tokens**, con las piezas de Spring Security 7.2 que fija Spring Boot 4.2:

| Paso | Pieza | Detalle |
|---|---|---|
| Login con Google | `oauth2Login` (OIDC) | Cliente web con secreto. El backend también usa PKCE S256 ante Google y comprueba el `nonce` del ID token |
| Estado del login | Sesión HTTP | Guarda el `state`, el reto PKCE, la dirección de regreso de la app y la versión del aviso que mostró. Solo vive durante el login, con cookie `Secure`, `HttpOnly` y `SameSite=Lax` |
| Regreso a la app | Código propio | Aleatorio, de un solo uso, vigente 60 segundos, guardado como hash y ligado al reto PKCE de la app |
| Canje, renovación y demo | Casos de uso de `auth` | Únicos lugares que entregan tokens, siempre en el cuerpo de la respuesta y nunca en una URL |
| Validación de cada petición | Resource Server con JWT | Sin estado: no usa la sesión HTTP ni consulta la base |

- El `sub` del token de acceso es el UUID interno del usuario, nunca el `sub` de Google. Lleva también `sid` (sesión), `pv` (versión del aviso) y `demo`.
- La aceptación del aviso se registra en el canje del código, no en el regreso de Google: así, quien solo complete un login que otro inició no acepta nada.
- `pv` es la versión aceptada al emitir el token. Se omite si el usuario no ha aceptado ninguna, y entonces la API responde 403 igual que con una versión anterior. Solo `demo` exime del aviso, nunca la falta de `pv`. Después de aceptar un aviso nuevo, la app renueva de inmediato para recibir un token con la versión actual.
- La comprobación compara `pv` con la versión que sirve el backend, sin consultar la base, y se aplica a toda ruta con token salvo una lista cerrada: leer el perfil, aceptar el aviso, cerrar sesión, reautenticarse y borrar la cuenta. Una ruta nueva la exige mientras nadie decida lo contrario.
- Si el login llega con una versión desactualizada, el token lleva la que el usuario ya hubiera aceptado, o ninguna.
- El `exp` de un token demo nunca pasa del vencimiento del demo, y a esos tokens no se les aplica la tolerancia de reloj. Así el demo termina a las 24 horas exactas sin consultar la base.
- El token de renovación no es un JWT: es `app_rt_` más 32 bytes aleatorios, y la base solo guarda su hash SHA-256. Un hash rápido basta porque el valor es aleatorio y no una contraseña.
- **La sesión termina 15 días después del login, se use o no.** Cada token de renovación vence con ella, y el de acceso nunca la sobrepasa. Renovar no la alarga, así que un token robado no sirve más allá de ese plazo aunque la víctima no vuelva a abrir la app.
- **Un código de login reutilizado con su verificador cierra la sesión que abrió**, porque no se sabe cuál de los dos es el ladrón. Sin el verificador solo se rechaza: si no, bastaría robar el código para sacar a la víctima. Funciona mientras la purga no borre el código.
- Los tokens de Google no se guardan. El backend lee el ID token una vez y lo descarta.
- La criptografía es de Spring Security y de Nimbus JOSE, que llega con él. No se escribe ninguna propia.
- Spring Security y el JWT viven en `auth.adapter`. El dominio y los casos de uso no los conocen ([ADR 0002](0002-arquitectura-hexagonal.md)).

## Alternativas

- **Spring Authorization Server:** es un servidor OAuth 2.1 completo, con registro de clientes, consentimiento y más rutas públicas. Aquí hay una sola app propia, y habría que adaptarlo para el demo, la rotación con detección de reúso y la pantalla Seguridad. Agrega superficie de ataque y memoria sin resolver nada pendiente.
- **Usar el ID token de Google como sesión:** dura una hora, no se puede revocar desde aquí y deja fuera al demo.
- **Un proveedor externo de identidad** (Auth0, Firebase, Neon Auth): menos código, pero otro tercero recibe datos personales y cada app depende de su plan y de sus límites.
- **Sesión HTTP para toda la API:** sencilla y revocable, pero en memoria se pierde cada vez que Render duerme el servicio, y en la base obliga a consultar Neon en cada petición.

## Consecuencias

- El proyecto es responsable de rotar, revocar y detectar el reúso. Cada regla necesita pruebas.
- Un login a medias se pierde si el servicio se reinicia. La app muestra un mensaje y se vuelve a intentar.
- Si se pierde la respuesta de una renovación, la app reintenta con un token ya rotado y se cierra esa sesión. La app renueva una sola vez a la vez para evitar la causa común. No se agrega un periodo de gracia, porque un ladrón también podría aprovecharlo.
- `exp://` como dirección de regreso sigue siendo un riesgo aceptado ([RA-01](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-01-regreso-del-login-por-exp-en-producción)).

## Cuándo revisarla

Si otra aplicación, propia o ajena, necesita entrar con estas cuentas. Entonces sí conviene un servidor OAuth completo.
