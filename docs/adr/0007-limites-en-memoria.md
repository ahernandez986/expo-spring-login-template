# ADR 0007: límites de intentos en memoria

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

El inicio de login, el canje, la renovación y el demo aceptan peticiones sin un token de acceso. Sin límites, permiten probar códigos, crear usuarios demo en masa o agotar las horas gratuitas de Neon.

Hay una sola instancia, sin Redis, y la IP nunca se guarda.

La IP tampoco es un dato firme. El backend ve la del proxy de Render y depende de `X-Forwarded-For`, que el cliente puede mandar con valores falsos. Un [artículo de Render](https://render.com/articles/how-render-handles-ddos-attacks) indica confiar en ese encabezado a través del proxy, pero en [su comunidad](https://community.render.com/t/ip-whitelisting/13292) reportan que los valores enviados por el cliente no se filtran.

## Decisión

Contadores de Bucket4j guardados en una caché de Caffeine, con tamaño máximo y vencimiento. Hay tres niveles, y una petición debe pasar todos los que le apliquen:

| Nivel | Se aplica a | Depende de la IP |
|---|---|---|
| Por IP | Inicio de login y de reautenticación, canje, renovación y demo | Sí |
| Global | Inicio de login y de reautenticación, canje, renovación y demo | No |
| Por sesión | Renovación, solicitud de reautenticación, y las rutas que piden un token de acceso | No |

- **Se revisan en ese orden.** El formato, la IP y el límite global van antes de consultar la base. Una petición rechazada por IP no gasta el límite global; si lo hiciera, una sola IP podría dejar fuera a todos.
- En la renovación, el límite por sesión va después de buscar el token, porque es opaco y antes no se sabe de qué sesión es. El reúso se detecta primero: un token ya rotado revoca la sesión aunque el límite esté agotado, y el límite solo se aplica a los tokens vigentes.
- **El límite por IP es una ayuda, no la defensa principal.** Las que no se pueden evadir cambiando un encabezado son la global y la de sesión, más el tope de 50 demos activos.
- **Es por sesión y no por usuario.** Si fuera por usuario, quien robe un token podría agotar el límite e impedir que la víctima cierre esa sesión desde otro teléfono.
- **La IP se lee de `CF-Connecting-IP`, y solo en Render**, que define `RENDER=true` en cada servicio. En otro lugar, o si falta el encabezado, se usa la dirección de la conexión. Nunca se toma `X-Forwarded-For`, cuyo inicio lo escribe el cliente.
- Las direcciones IPv6 se agrupan por /64, porque una conexión suele controlar todo ese rango.
- Al superar un límite, la API responde 429 con Problem Details y `Retry-After`. El inicio de login es la excepción: lo abre un navegador, que mostraría el JSON, así que regresa a la app con el error y los segundos de espera.
- La IP solo existe en memoria. No va a la base, a logs ni a métricas.
- El tope de 50 demos se cuenta en la base, con las altas de una en una: cada una toma un [bloqueo de transacción](https://www.postgresql.org/docs/18/explicit-locking.html#ADVISORY-LOCKS) antes de contar, así que varias simultáneas no lo pasan. Al llegar al tope, la API responde 503 y `Retry-After` indica cuándo termina el primer demo activo.
- Un demo que cierra sesión conserva su lugar hasta las 24 horas. Si lo liberara, entrar y salir permitiría crear usuarios sin llegar nunca al tope.
- Las rutas públicas con cuerpo, las de reautenticación y la aceptación del aviso rechazan con 413 los de más de 4 KB. Se cuentan los bytes que llegan, porque `Content-Length` puede faltar o ser falso.

**Cifras.** Cada límite permite todos sus intentos de golpe y los recupera poco a poco durante el periodo:

| Ruta | Por IP | Global | Por sesión |
|---|---|---|---|
| Inicio de login | 10 en 10 min | 60 en 10 min | |
| Canje | 10 en 10 min | 60 en 10 min | |
| Renovación | 30 en 10 min | 120 en 10 min | 10 en 10 min |
| Rutas con token de acceso | | | 60 por minuto |
| Demo | 3 por hora | 20 por hora | |
| Solicitud de reautenticación | | | 5 en 10 min |
| Inicio de reautenticación en el navegador | 10 en 10 min | 60 en 10 min | |

El inicio de reautenticación es público, porque el navegador no tiene un token. Cuenta aparte del login, para que ninguno agote los intentos del otro. Su canje solo usa el límite de las rutas con token.

En el demo, los 3 lugares se recuperan juntos al cumplirse la hora; alrededor de ese cambio pueden juntarse hasta 6 altas.

**Medición del proxy.** El 22 de diciembre de 2026 se creó en Render un servicio temporal, en la misma región que el backend, que solo devolvía los encabezados recibidos. Se le mandaron valores falsos:

| Encabezado falso | Qué recibe el servicio |
|---|---|
| `X-Forwarded-For` | El valor falso al principio y, después, la IP real, la de Cloudflare y una privada |
| `True-Client-IP` | La IP real, que reemplaza a la falsa |
| `CF-Connecting-IP` | Nada: Cloudflare responde 403. Sin falsificarlo, trae la IP real |

Se eligió `CF-Connecting-IP` y no la tercera posición de `X-Forwarded-For` desde el final, porque si Render quitara un salto, esa posición la escribiría el cliente.

**Dependencias:** Bucket4j 8.23.0, solo su núcleo, y Caffeine 3.3.1, que ya fija Spring Boot. No se usa el módulo de Bucket4j para Caffeine: está pensado para su API de almacenamiento compartido y se compila contra Caffeine 2.9.3. Una caché de contadores locales basta.

## Alternativas

- **Redis:** contadores compartidos que sobreviven a un reinicio. No hay varias instancias que coordinar.
- **Contadores en PostgreSQL:** sobreviven, pero cada intento abusivo despertaría a Neon, justo lo que se quiere evitar, y habría que guardar la IP.
- **Un contador propio:** pocas líneas, con errores fáciles de concurrencia y de cambio de ventana.
- **El firewall de Render o de Cloudflare:** detiene ataques de red, pero no conoce usuarios ni sesiones. Uno propio en Cloudflare exige un dominio de pago.

## Consecuencias

- **No evitan que se agoten las horas de Neon.** La base se duerme tras [5 minutos sin consultas](https://neon.com/docs/introduction/scale-to-zero), y el plan gratuito alcanza para [unas 400 horas al mes](https://neon.com/docs/introduction/plans). Una petición cada pocos minutos, con un token, un código de login o una solicitud de reautenticación inventados de formato válido, la mantiene despierta y agota el mes en unos 17 días ([RA-03](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-03-límites-por-ip-que-dependen-del-proxy-de-render)).
- Los contadores se reinician con cada despliegue o cuando el servicio despierta ([RA-03](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-03-límites-por-ip-que-dependen-del-proxy-de-render)). El tope de demos activos no, porque cuenta filas en la base.
- Un ataque puede agotar un límite global y dejar fuera a usuarios legítimos mientras dure. Bastan 6 IP para el inicio de login, el canje o el inicio de reautenticación, y 4 para la renovación. Se prefiere eso a agotar la cuota del mes.
- Con 3 altas por hora por IP, y 20 en total, 7 IP pueden llenar en unas 2 horas los 50 lugares del demo y dejarlo sin servicio hasta 24 horas. Una sola IP también puede llenarlos, en unas 16 horas, y quien repita las altas cada día puede mantener el demo sin servicio.
- Personas detrás de una misma red comparten el límite por IP.
- La caché tiene tamaño máximo, así que un ataque con muchas IP no agota la memoria. A cambio, puede expulsar contadores; el límite global sigue contando.

## Cuándo revisarla

Si hay más de una instancia, si Render deja de usar Cloudflare, o si alguien mantiene despierta la base a propósito.
