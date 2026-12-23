# Modelo de amenazas

Cubre el login que trae la plantilla. Cada app lo revisa al empezar, agrega las amenazas de sus propios módulos y lo actualiza cuando cambie algo que toque datos, accesos o servicios externos. **Implementado** significa que una prueba lo comprueba, salvo que diga otra cosa. Los riesgos con detalle propio están al final, como RA (aceptados) y RP (con controles).

## Activos y límites de confianza

- **Activos:** nombre y correo de cada persona, tokens de sesión, su cuenta de Google y los secretos de la base, del servidor y de Google.
- **Límites de confianza:** el iPhone (la app en Expo Go), internet, el backend, la base, Google como proveedor de identidad y GitHub con su CI. El análisis supone Render y Neon; con otros servicios hay que revisarlo, sobre todo [RA-03](#ra-03-límites-por-ip-que-dependen-del-proxy-de-render).
- **Fuera de alcance:** un iPhone con jailbreak.

```mermaid
flowchart LR
  M[App en Expo Go] -->|JWT| API[Backend en Render]
  M -->|login| G[Google]
  API -->|OIDC| G
  API -->|TLS| DB[(Neon)]
  GH[GitHub y CI] -->|despliegue| API
```

## Análisis STRIDE

### Login

| | Amenaza | Control | Estado |
|---|---|---|---|
| S | Otro proyecto en Expo Go recibe el código de regreso | PKCE obligatorio, lista exacta de direcciones y código de un solo uso de 60 s, que un verificador incorrecto también gasta. Reutilizarlo con su verificador cierra la sesión que abrió, mientras la purga no lo borre ([RA-01](#ra-01-regreso-del-login-por-exp-en-producción)) | Implementado |
| S | Entra una cuenta de Google no autorizada | Lista exacta de correos en una variable de entorno, solo `@gmail.com` y con `email_verified=true`; vacía, no entra nadie. Se revisa antes de abrir la base. La identidad es el `sub`, nunca el correo | Implementado |
| S | Alguien usa un ID token ajeno, o hace que el navegador de otra persona termine su login | El `state`, el `nonce` y el PKCE ante Google son propios de cada login y viven en una sesión HTTP que termina al volver. Un regreso que no se reconoce responde 400 sin redirigir | Implementado |
| S | Un enlace abre la app con un código o una ruta para iniciar sesión o ejecutar una acción | Todo enlace externo abre la app en su inicio, sin su ruta ni sus parámetros. El regreso del login solo lo recibe el navegador que la app abrió, y se comprueban la dirección y el `state` antes del canje | Implementado |
| E | Alguien cierra sesión sin red y su sesión sigue abierta en el servidor | La app borra los tokens del teléfono e intenta avisar al servidor una sola vez. Riesgo restante: quien ya tuviera una copia del token de renovación puede seguir usándola. Se cierra desde la pantalla Seguridad de otra sesión, o sola a los 15 días del login | Documentado |
| T | Una petición falsifica `Host` o `X-Forwarded-*` para que Google regrese a otra dirección | La dirección sale solo de la configuración | Implementado |
| I | Los tokens de Google quedan en memoria | Spring guarda por defecto el cliente autorizado, con el token de acceso; se reemplaza por uno que no guarda nada. El ID token solo se lee durante el regreso | Implementado |
| T | Alguien fabrica o altera un JWT | ES256 con llaves en JWKS y `kid`, lista cerrada de algoritmos, validación de `iss`, `aud`, `exp` y `nbf` | Implementado |
| T | Alguien confunde al validador: `alg` en `none`, HS256 firmado con la llave pública o un `kid` inventado | Solo ES256. El `kid` elige entre las llaves configuradas; nunca se descarga una ni se usa la que venga en el token ([ADR 0005](adr/0005-llaves-es256-y-rotacion.md)) | Implementado |
| S | Se filtra la llave privada y alguien firma tokens de cualquier usuario | Solo en una variable secreta de Render, nunca en el repositorio, en logs ni en el JWKS. Rotación de emergencia sin conservar la llave anterior; las sesiones legítimas renuevan. Si también se expuso la base, se cambian todos los secretos y se borran todas las sesiones ([ADR 0005](adr/0005-llaves-es256-y-rotacion.md)) | Implementado. La rotación de emergencia tiene guía, pero no se ha ensayado |
| S | Alguien reautentica con otra cuenta de Google para borrar la cuenta de la víctima | El `sub` debe ser el del usuario de la sesión, con el `nonce` de esa solicitud. El permiso es de un solo uso, dura 5 minutos y está ligado a la sesión ([RA-04](#ra-04-el-backend-no-puede-probar-que-la-contraseña-se-escribió-de-nuevo)) | Implementado |
| S | Con un token robado, alguien inicia la reautenticación y le manda el enlace a la víctima para que la complete | Completar el login no activa nada. El código regresa a la app de la víctima, que no tiene el verificador; el ladrón tiene la sesión y el verificador, pero no el código. Riesgo restante: otro proyecto en Expo Go que reciba el código ([RA-01](#ra-01-regreso-del-login-por-exp-en-producción), [ADR 0006](adr/0006-reautenticacion.md)) | Implementado |
| R | Alguien le manda a la víctima un enlace de login con la versión vigente del aviso, para que quede registrada una aceptación que ella no vio | La aceptación se registra solo al canjear el código, que exige el verificador PKCE de quien inició el login. Riesgo restante: la versión la declara la app, así que prueba qué versión declaró, no que se leyó. Si el aviso cambia mientras se ve la bienvenida, la app lo dice antes de abrir Google. Con un token de acceso robado, vigente 15 minutos, alguien también podría aceptar una versión nueva en lugar de la víctima; no queda registro de qué sesión aceptó | Implementado |
| E | Alguien usa la API sin aceptar el aviso vigente, por ejemplo con un token sin versión o en una ruta nueva | Toda ruta con token lo exige, salvo una lista cerrada que una prueba compara con el contrato. La falta de versión nunca exime ([ADR 0004](adr/0004-emision-propia-de-tokens.md)) | Implementado |
| I | El correo de contacto del aviso, que es público, revela quién es el dueño o recibe spam | Cuenta dedicada, en una variable de Render y nunca en el repositorio. Riesgo restante: cualquiera que conozca la dirección del backend puede leerlo | Variable: implementado. Cuenta dedicada: la crea cada app |
| S | Una respuesta alterada hace que la app abra otra dirección para reautenticar | La app solo abre la ruta exacta de reautenticación en la dirección de la API que ya usa, y comprueba la dirección de regreso y el `state` antes del canje | Implementado |
| I | El permiso para borrar la cuenta, o el nombre y el correo, quedan guardados en el teléfono | Solo viven en memoria. El Keychain solo guarda los tokens | Implementado |
| R | La app dice que la cuenta se borró cuando no fue así, o al revés | Solo lo afirma con la respuesta del servidor. Si se pierde, lo dice y permite comprobarlo | Implementado |
| E | Quien toma el iPhone desbloqueado cierra las demás sesiones para que su dueño no lo note en otro dispositivo | La app pide el código del iPhone antes de cerrarlas. Riesgo restante: lo comprueba el teléfono, así que no detiene a quien robe un token y llame directo a la API. Un iPhone sin código no lo pide | Implementado |
| R | Un ataque contra el login pasa sin dejar rastro | Cada rechazo suma a una métrica por tipo y deja como máximo una línea por minuto y tipo en el log, con cuántos hubo. Nunca dice quién ni con qué. Riesgo restante: nadie recibe una alerta; el log se revisa a mano | Implementado |
| S | Alguien entra con Google y no termina el canje, y su nombre y correo quedan guardados sin aceptar el aviso | La purga lo borra desde las 24 horas, cuando ya no tiene códigos ni sesiones ([RA-05](#ra-05-datos-vencidos-que-tardan-en-borrarse)) | Implementado |
| R | El usuario niega un inicio de sesión o una revocación | Eventos de seguridad sin datos sensibles, guardados 90 días y visibles en la pantalla Seguridad. Excepción: si alguien nunca aceptó el aviso y se queda sin sesiones, la purga borra su usuario y sus eventos desde las 24 horas, incluso el aviso de un token reutilizado. | Implementado |
| I | Un token aparece en una URL, un log o el almacenamiento del teléfono | Nunca en la URL de regreso ni en logs; solo en SecureStore, ligado al servidor que los emitió, y no se pueden restaurar en otro teléfono; el de renovación se guarda como hash. Una prueba falla si la app usa otro almacenamiento o escribe en el log | Implementado |
| I | La IP de una persona queda guardada y revela dónde estuvo | Solo existe en memoria, para los límites. Ninguna tabla, log ni métrica la contiene | Implementado |
| I | Un correo, el `sub` de Google o un token llega a los eventos de seguridad o a los logs | La tabla de eventos no tiene esas columnas. Un correo no autorizado solo deja un log sin el correo y una métrica. Pruebas que revisan eventos y logs | Implementado |
| D | Intentos masivos de login, canje o renovación | Límites por IP y globales antes de consultar la base, y por sesión en cuanto se conoce. Cuerpos de más de 4 KB, rechazados sin leerlos completos ([ADR 0007](adr/0007-limites-en-memoria.md)) | Implementado |
| D | Alguien falsifica `X-Forwarded-For` para evadir el límite por IP o bloquear a otro | Nunca se usa. La IP sale de `CF-Connecting-IP`, que Cloudflare no deja falsificar, y solo en Render. Los límites globales y por sesión no dependen de la IP ([RA-03](#ra-03-límites-por-ip-que-dependen-del-proxy-de-render)) | Implementado |
| D | Alguien consulta la base cada pocos minutos con tokens, códigos de login o solicitudes de reautenticación inventados para que Neon no se duerma y se agoten sus horas del mes | La consulta de salud no usa la base. Con datos inventados no hay control: ningún límite razonable lo evita ([RA-03](#ra-03-límites-por-ip-que-dependen-del-proxy-de-render)) | Documentado, sin control |
| D | Muchas conexiones envían un cuerpo muy despacio y ocupan los hilos del servidor | Sin control: Tomcat limita la espera entre lecturas, no la total. Pasa en cualquier ruta, incluso después de responder 401, así que un plazo en el filtro del tamaño no basta. No se midió si el proxy de Render junta el cuerpo antes de reenviarlo | Documentado, sin control |
| D | Dos renovaciones simultáneas del mismo teléfono parecen un reúso y cierran la sesión | La app hace una sola renovación a la vez. Si se pierde la respuesta, hay que entrar de nuevo; no hay periodo de gracia, porque también serviría a un ladrón ([ADR 0004](adr/0004-emision-propia-de-tokens.md)). Antes de renovar, la app espera a que el servidor despierte, para no perder la respuesta | Implementado |
| E | Un token de renovación robado mantiene la sesión | Rotación en cada uso; si se reutiliza uno ya rotado, aunque haya vencido, se revoca toda la sesión. Los rotados se conservan mientras viva la sesión ([ADR 0009](adr/0009-purga-sin-sondeo.md)). La sesión termina 15 días después del login, y renovar no la alarga. Riesgo restante: si la víctima no vuelve a abrir la app, el ladrón sigue dentro hasta ese día, o hasta que ella cierre esa sesión desde la pantalla Seguridad. Borrar la cuenta exige un login reciente. No hay DPoP, que ligaría el token al teléfono | Implementado, sin DPoP |
| E | El token de una cuenta borrada o de una sesión cerrada sigue sirviendo hasta vencer | Lista en memoria de usuarios y sesiones revocados, revisada en cada petición durante 16 minutos ([ADR 0008](adr/0008-revocacion-en-memoria.md), [RA-02](#ra-02-un-token-revocado-puede-servir-tras-un-reinicio)) | Implementado |

### Datos guardados

| | Amenaza | Control | Estado |
|---|---|---|---|
| S | Un usuario ve datos de otro (BOLA) | Toda consulta de datos personales filtra por el usuario autenticado. `IsolationTests` exige un ataque entre dos usuarios para cada operación con token, así que una ruta nueva sin el suyo no pasa CI | Implementado |
| T | La base cambia fuera del control de versiones | Solo migraciones de Flyway, con un rol de migraciones dueño de la base que no crea roles ni bases. La app usa otro rol, que solo se conecta y lee y escribe datos | Flyway: implementado. Rol: se configura en la base |
| R | No queda rastro del borrado de una cuenta | Evento de seguridad con `user_id`, sesión y dispositivo nulos, guardado 90 días. Dice que se borró una cuenta y cuándo, no cuál ([ADR 0011](adr/0011-borrado-de-cuenta-entre-modulos.md)) | Implementado |
| I | Se filtra la base o sus respaldos | TLS con `sslmode=require` y channel binding, tokens como hash y solo los datos que el login necesita. Secretos solo en variables de entorno del servidor | Datos mínimos: implementado. TLS y secretos: se configuran al desplegar |
| I | Un error revela valores de la base | Problem Details sin mensajes de excepción; detalles de PostgreSQL y mensajes ocultos en logs ([RP-02](#rp-02-texto-sensible-en-eventos-guardados-o-en-logs)) | Implementado |
| D | Se agotan las horas de cómputo gratuitas de Neon | Sin sondeos constantes; pool sin conexiones inactivas ni keepalive | Implementado |
| E | Inyección SQL | Consultas parametrizadas. `auth` usa `JdbcClient` con parámetros con nombre, y ningún valor se une al texto del SQL | Implementado |
| E | Un fallo en la app daña el esquema | Flyway migra con el rol dueño de la base; la app usa otro rol que solo lee y escribe datos, sin acceso al historial de migraciones. Spring Modulith no crea tablas por su cuenta. El arranque falla si el rol de la app no existe. `DatabaseRolesTests` lo comprueba. Riesgo restante: Flyway corre al arrancar, así que la contraseña del rol de migraciones está en el proceso de la app; quien ejecute código ahí obtiene ese rol, que solo es dueño de esta base y no pertenece a `neon_superuser` | Implementado; en la base real, al configurar el rol |

### Desarrollo y cadena de suministro

| | Amenaza | Control | Estado |
|---|---|---|---|
| T | Una dependencia, acción o imagen comprometida | Acciones por SHA, imágenes por digest, lockfiles, espera de 7 días en Dependabot, y CodeQL solo en repositorios públicos ([RP-04](#rp-04-dependencias-acciones-o-imágenes-comprometidas)) | Implementado |
| R | No se sabe quién cambió `main` | Solo por PR con checks obligatorios, con su historial en GitHub. Un ruleset no se copia al crear una app desde la plantilla: hay que configurarlo ([CONTRIBUTING.md](../CONTRIBUTING.md)). Los commits no están firmados, así que no prueban su autoría. En un repositorio privado con el plan gratuito no está disponible | Se configura en cada repositorio |
| I | Se publica un secreto o un dato real | gitleaks antes de cada push y en CI; escaneo y bloqueo de secretos de GitHub, que también se activa en cada repositorio, pero no en uno privado con el plan gratuito; solo datos inventados | gitleaks: implementado. GitHub: se configura |
| I | Se roba el token de SonarQube Cloud, si la app lo usa | Job separado y limpio ([RP-03](#rp-03-robo-de-sonar_token-en-ci)) | Implementado |
| I | El backend se abre a la red local con `BACKEND_BIND`, por HTTP sin TLS | Cerrado por defecto y solo el puerto del backend; sin un token solo responden la consulta de salud, las llaves públicas, el aviso de privacidad con su correo de contacto, las tres rutas del login (inicio, regreso y canje), el inicio de la reautenticación y la renovación. Con el login apagado, las rutas del login no consultan la base; la renovación sí. El login se prueba con el backend desplegado o un túnel HTTPS, nunca por la red local | Implementado, salvo la última regla |
| E | Un cambio llega a producción sin revisión | `main` exige PR y sus checks, y el servidor despliega solo después de CI. En un repositorio privado con el plan gratuito no está disponible el ruleset: queda el riesgo de un push directo a `main`, que se despliega sin revisión si CI pasa | Se configura en cada repositorio y servicio |

## Riesgos aceptados

Se aceptaron al construir el login en Control de Gastos. **Quien crea una app desde la plantilla debe leerlos y decidir si también los acepta.**

### RA-01: regreso del login por `exp://` en producción

- **Riesgo:** mientras la app se distribuya con Expo Go, `exp://` pertenece a Expo Go, no a esta app. Otro proyecto abierto en Expo Go podría recibir el código de regreso.
- **Controles obligatorios:**
  - Lista de URL exactas, sin comodines ni prefijos.
  - PKCE obligatorio: el código no sirve sin el verificador.
  - Código de un solo uso, con vigencia de 60 segundos y guardado como hash.
  - Ningún token en la URL de regreso.
- **Riesgo restante:** PKCE protege un código interceptado, pero no impide que un proyecto malicioso inicie su propio login e imite a la app. **En la reautenticación tampoco protege** si el ladrón es quien la inició: con un token de acceso robado pide una solicitud con su propio verificador, convence a la víctima de completar el login, y un proyecto malicioso en su Expo Go le pasa el código. En menos de 60 segundos podría borrar la cuenta. Exige las tres cosas a la vez: el token robado, el proyecto malicioso y la cooperación de la víctima.
- **Se elimina cuando:** exista compilación nativa. Entonces se retira `exp://` y se acepta solo el esquema propio.
- **Verificación:** `GoogleLoginTests` cubre la URL no listada, el verificador ausente o incorrecto, el método `plain`, el código vencido y el reutilizado, también a la vez.

### RA-02: un token revocado puede servir tras un reinicio

- **Riesgo:** la lista de revocación vive en memoria. Si el backend se reinicia justo después de cerrar una sesión o borrar una cuenta, su token de acceso puede servir **hasta 15 minutos y 30 segundos** desde que se emitió: 15 minutos de vigencia y 30 segundos de tolerancia de reloj. En un despliegue pasa lo mismo, porque la versión nueva no conoce lo que revocó la anterior. Quitar un correo de la lista autorizada tiene la misma ventana, porque se comprueba al renovar. Un código de login emitido justo antes del cambio la alarga hasta 60 segundos, porque el canje no revisa la lista.
- **Controles:**
  - La renovación consulta la base, así que esa sesión nunca obtiene otro token.
  - Ver y cerrar sesiones, ver los eventos de seguridad, ver el perfil y aceptar el aviso también consultan la base. Un token robado de una sesión cerrada no puede cerrar las legítimas, y al intentarlo vuelve a la lista.
  - Borrar la cuenta exige además un permiso de reautenticación, que se guarda en la base. Pedirlo, canjearlo y usarlo comprueban en la base que la sesión siga abierta. La base impide además que un permiso mezcle la sesión de otro usuario, y lo borra con su sesión.
  - Las filas de `auth` de una cuenta borrada ya no existen: ese token no encuentra datos. Los de otros módulos pueden seguir pendientes de borrar, y ese token podría leerlos o crear filas huérfanas; la app que los agregue debe resolverlo ([ADR 0011](adr/0011-borrado-de-cuenta-entre-modulos.md)).
- **Riesgo restante:** quien tenga el token robado de una sesión cerrada puede leer y editar los datos de ese usuario durante esa ventana.
- **Se elimina cuando:** la revocación se comparta entre reinicios, por ejemplo al consultar la base ([ADR 0008](adr/0008-revocacion-en-memoria.md)).
- **Verificación:** `SessionTests` y `AccessTokenTests`: una sesión revocada se rechaza en la siguiente petición, también durante los 30 segundos de tolerancia, y tras un reinicio no puede administrar las demás. `AuthSchemaTests` y `AccountDeletionTests` cubren el permiso.

### RA-03: límites por IP que dependen del proxy de Render

- **Riesgo:** el backend solo conoce la IP por lo que agrega el proxy de Render, que podría cambiar sin aviso, y el cliente puede mandar valores falsos. Además, los contadores se reinician en cada despliegue o despertar del servicio.
- **Controles:**
  - Límites globales y por sesión, que no usan la IP.
  - La IP sale de `CF-Connecting-IP`. En la medición del 22 de diciembre de 2026, Cloudflare rechazó con 403 a quien lo mandaba falso ([ADR 0007](adr/0007-limites-en-memoria.md)). Si falta, todos comparten el límite de la conexión, que es más estricto.
- **Riesgo restante:** un atacante puede agotar un límite global y dejar fuera a usuarios legítimos mientras dure el ataque. Bastan 6 IP para el inicio de login, el canje o el inicio de reautenticación, y 4 para la renovación; en IPv6, igual número de redes /64, que un solo cliente puede tener. Mientras el límite del inicio de reautenticación esté agotado, nadie puede borrar su cuenta. Personas en la misma red comparten el límite por IP.
- **Fuera de Render:** se usa la dirección de la conexión. Detrás de otro proxy es la misma para todos, así que una sola persona agota el límite por IP de todos, por ejemplo los 10 inicios de login. Definir `RENDER=true` en otro servicio sería peor, porque el cliente podría falsificar el encabezado. Quien use otro servidor debe adaptar `ClientAddress` a su proxy y medirlo, como hizo el [ADR 0007](adr/0007-limites-en-memoria.md).
- **Riesgo restante, las horas de Neon:** la base se duerme tras 5 minutos sin consultas, y el plan gratuito alcanza para unas 400 horas al mes. Una sola petición cada pocos minutos, con un token, un código de login o una solicitud de reautenticación inventados de formato válido, la mantiene despierta y agota el mes en unos 17 días; después nadie puede usar la app hasta el mes siguiente. La solución para los valores inventados sería que los tokens, los códigos y las solicitudes lleven una firma que se compruebe sin consultar la base. Cambia su formato, así que necesita su propio ADR. La consulta de salud, que es pública, no usa la base; si Render duerme, cualquier petición lo arranca y Flyway sí la consulta, una vez por arranque.
- **Se elimina cuando:** Render documente un encabezado que el cliente no pueda alterar, los contadores vivan fuera del proceso y un token, un código o una solicitud inventados se rechacen sin consultar la base.
- **Verificación:** `LimitTests` manda encabezados falsos contra los límites por IP y global, y `GoogleLoginTests` comprueba que fuera de Render no se confía en ninguno. Al pasar el límite, el inicio de login regresa a la app, nunca a una dirección fuera de la lista.

### RA-04: el backend no puede probar que la contraseña se escribió de nuevo

- **Riesgo:** Google no entrega `auth_time`, así que el backend sabe que hubo un login nuevo para su `nonce`, pero no si alguien escribió la contraseña, la llenó el Llavero de iCloud o el navegador ya tenía una sesión. La sesión efímera la abre la app; un cliente modificado podría omitirla.
- **Controles:**
  - Mismo `sub` que el usuario de la sesión, `nonce` propio e `iat` de menos de 5 minutos.
  - Permiso de un solo uso, vigente 5 minutos, que solo obtiene la app que empezó la solicitud.
  - La reautenticación deja un evento de seguridad. Si después se borra la cuenta, ese evento se va con ella y solo queda el de cuenta borrada, sin identificador.
- **Riesgo restante:** quien tenga el teléfono desbloqueado y pueda usar su Llavero puede reautenticar. Quien robe solo un token de esta app no puede, porque le falta la cuenta de Google.
- **Se elimina cuando:** Google entregue `auth_time` y el backend lo exija.
- **Verificación:** `AccountDeletionTests` cubre otro `sub`, `nonce` distinto, `iat` de 5 minutos, permiso vencido, permiso reutilizado y código canjeado desde otra sesión o sin su verificador. El comportamiento de iOS se probó a mano dos veces en Control de Gastos, con el mismo resultado; una app nueva lo repite en su primer login real.

### RA-05: datos vencidos que tardan en borrarse

- **Riesgo:** no hay tarea programada, para que Neon se suspenda. Lo vencido se borra al arrancar o con la siguiente petición que traiga un token de acceso válido y no sea rechazada por el aviso de privacidad, como máximo una vez por hora, así que **puede durar hasta un día más** con el uso normal. Si nadie usa el servicio, dura hasta que alguien lo despierte. El caso más sensible es quien entró con Google y nunca aceptó el aviso: se borra desde las 24 horas, y su fila tiene nombre, correo y `sub` de Google ([ADR 0009](adr/0009-purga-sin-sondeo.md)).
- **Controles:**
  - Un código, un permiso o un token de renovación vencidos dejan de servir en ese instante, exista o no la fila, porque cada uso compara su fecha. El token de acceso de una sesión vencida puede servir 30 segundos más, por la tolerancia de reloj, en las rutas que no consultan la sesión en la base.
  - Solo un correo autorizado puede crear una fila, y quien no aceptó el aviso no puede usar la app.
  - El aviso de privacidad dice que el borrado no ocurre a una hora exacta.
- **Riesgo restante:** los datos ocupan espacio y estarían en una copia de la base que se filtrara antes de la limpieza.
- **Se elimina cuando:** la app use una base que no se suspenda y permita una tarea programada ([ADR 0009](adr/0009-purga-sin-sondeo.md)).
- **Verificación:** `PurgeTests` cubre la purga con un reloj inyectado, también contra un login simultáneo, y la de quien no terminó el canje.

## Riesgos con controles

### RP-02: texto sensible en eventos guardados o en logs

- **Riesgo:** los eventos entre módulos se guardan en PostgreSQL hasta procesarse. Si llevaran datos personales, sobrevivirían al borrado de la cuenta. Un error de la base también podría copiarlo a los logs.
- **Controles:**
  - Los eventos son `record` con campos `UUID`. Las reglas de arquitectura lo comprueban en CI.
  - Los eventos terminados se borran.
  - El detalle de los errores de PostgreSQL, que puede incluir valores de la fila, no se registra.
  - Los mensajes de los errores inesperados en peticiones web se ocultan antes de llegar a los logs y a la respuesta. Se conservan el tipo de error y su ubicación en el código.
- **Riesgo restante:** un evento que siempre falla queda guardado sin fecha límite, solo con su identificador. No hay cola de errores. El mensaje de un error en un listener sí llega a los logs, y un mensaje escrito en el código podría incluir texto; revisarlo en cada PR. El mensaje principal de PostgreSQL también puede citar un valor inválido; validar antes de convertir texto en SQL.
- **Verificación:** `OutboxTests`, `ArchitectureTests` y `ContractTests`.

### RP-03: robo de `SONAR_TOKEN` en CI

- **Riesgo:** el token permite publicar análisis en SonarQube Cloud con la cuenta de quien lo creó. Una dependencia comprometida que corra en las pruebas podría robarlo o alterar Maven para robarlo después.
- **Controles:**
  - El análisis corre en otro job, en una máquina limpia y sin la caché de Maven. Solo recibe las clases compiladas y el reporte de cobertura, que son datos y no se ejecutan.
  - Solo el paso del análisis recibe el token. Las acciones están fijadas por SHA y los permisos son de solo lectura.
  - Los PR desde forks y de Dependabot no reciben secretos y omiten el análisis.
- **Riesgo restante:** el job del análisis usa el `pom.xml` y el wrapper de Maven de la rama, así que una rama de este repositorio podría alterarlos. Por eso conviene que solo personas de confianza puedan crear ramas. Código malicioso en las pruebas tampoco llega al token, pero podría alterar las clases o el reporte y falsear el resultado del análisis. Las acciones las actualiza Dependabot, así que esos PR se revisan con cuidado (RP-04). El token es personal y caduca. Si SonarQube Cloud ofrece en el plan gratuito un token limitado a un proyecto, conviene usarlo.
- **Verificación:** revisión del workflow en cada PR que lo cambie.

### RP-04: dependencias, acciones o imágenes comprometidas

- **Riesgo:** una versión maliciosa de una librería, una acción de GitHub o una imagen de Docker podría ejecutar código en CI, en el teléfono o en producción, si el servidor despliega `main` en cuanto pasa CI.
- **Controles:**
  - Las acciones están fijadas por SHA y las imágenes por digest. Las pruebas usan la misma imagen de PostgreSQL que Docker Compose.
  - Los lockfiles de npm fijan versiones con integridad, y `npm ci --ignore-scripts` no ejecuta scripts de instalación. El wrapper de Maven verifica su SHA-256.
  - Dependabot espera 7 días antes de proponer una versión nueva. Ningún PR se fusiona automáticamente.
  - En un repositorio público, CodeQL analiza el código y los workflows en cada PR y cada lunes.
- **Riesgo restante:** en un repositorio privado CodeQL no corre, y nada lo sustituye. las actualizaciones de seguridad no esperan esos 7 días. La imagen auxiliar `testcontainers/ryuk` se descarga por etiqueta y accede a Docker durante las pruebas, aunque en ese job no hay secretos. Las dependencias de Maven no están fijadas por hash. Expo y Jest pueden traer dependencias con alertas que solo su propia actualización resuelve: cada app decide si las acepta y deja aquí por qué.
- **Verificación:** alertas de CodeQL y de Dependabot en la pestaña Security del repositorio.
