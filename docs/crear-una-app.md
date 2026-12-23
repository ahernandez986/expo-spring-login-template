# Crear una app desde la plantilla

Sigue los pasos en orden. Los detalles están en [CONTRIBUTING.md](../CONTRIBUTING.md); aquí solo está lo que hay que hacer y cuándo.

**Dos apps nunca comparten llave de firma, cliente de Google ni base de datos.** Si las compartieran, un fallo en una abriría la otra.

## 0. Qué necesitas

- Git, Docker con Compose, Java 25, Node 24 y [gitleaks](https://github.com/gitleaks/gitleaks) 8.30.1.
- Un iPhone con Expo Go, en la misma red que la computadora, y una cuenta gratuita de Expo. La versión del SDK de `mobile/package.json` debe ser la que Expo Go soporta en la App Store.
- [cloudflared](https://github.com/cloudflare/cloudflared/releases/latest), gratuito y sin cuenta, para probar el login en el iPhone.
- Una cuenta de Google para configurar el login, y otra para probar el rechazo. Solo pueden entrar correos `@gmail.com`.

## 1. Crea el repositorio

1. En GitHub, elige **Use this template > Create a new repository**. No copia el historial.
2. Decide si será público. En uno privado CodeQL no corre, y con el plan gratuito tampoco hay ruleset: nada impide fusionar con checks fallidos ni hacer push directo a `main`.
3. Clónalo y activa la revisión de secretos antes de cada push:

   ```bash
   git config core.hooksPath .githooks
   ```

## 2. Pon los nombres de tu app

En una rama nueva y sin otros cambios:

```bash
git switch -c feat/app-names
node scripts/rename-app.mjs --name "Mis Recetas" --package mx.example.recetas --slug mis-recetas --prefix recetas --owner tu-usuario
```

| Opción | Dónde se usa | ¿Se puede cambiar después? |
|---|---|---|
| `--name` | App, aviso de privacidad y README | Sí. En el aviso exige una versión nueva |
| `--package` | Paquetes de Java. Usa un dominio tuyo al revés, con tres partes o más | Sí, a mano |
| `--slug` | Enlaces de la app, `iss` y `aud` de los tokens, base local | Sí. Los tokens se renuevan solos |
| `--prefix` | Inicio de los tokens de renovación, para que gitleaks los reconozca | **No, con la app en uso** |
| `--owner` | Quién revisa los cambios, en `CODEOWNERS` | Sí |

El script comprueba todo antes de escribir. Al final se borra a sí mismo, junto con su prueba y su workflow, y también `backend/target`. Si algo salió mal, `git reset --hard && git clean -d --force` lo deshace. **Ese comando borra todo lo que no esté en un commit,** así que revisa y guarda el resultado antes de seguir:

```bash
git add --all && git diff --cached
git commit -m "feat: give the app its own names"
```

## 3. Revisa lo que el script no decide

- [ ] **`mobile/src/identity.ts`:** logo, resumen y características de Bienvenida.
- [ ] **`mobile/src/theme/tokens.ts`:** colores. Una prueba comprueba su contraste.
- [ ] **`README.md`:** qué hace la app.
- [ ] **Aviso de privacidad** (`docs/aviso-de-privacidad.md`): dice qué datos guarda la app, que usa Render y Neon, que sus servidores están en Estados Unidos y que los respaldos duran hasta 30 días. Corrígelo si no es tu caso, y pon la fecha en que empieza. Mientras nadie lo haya aceptado puedes cambiar la versión 1: copia el archivo a `backend/src/main/resources/privacy-notice.md` y pon su SHA-256 en `PrivacyNoticeTextTests`. Después, cada cambio es [una versión nueva](../CONTRIBUTING.md#privacy-notice).
- [ ] **[Modelo de amenazas](threat-model.md):** lee los riesgos aceptados y decide si también los aceptas. Si no usarás Render, empieza por RA-03.
- [ ] **`SECURITY.md`:** los plazos de respuesta son una promesa tuya. Si el repositorio es privado, da otro contacto. Revisa también qué queda dentro del alcance.
- [ ] **`LICENSE`:** la plantilla usa MIT. Si el código no es tuyo, conserva ese aviso aunque tu app tenga otra licencia.
- [ ] **`CLAUDE.md`:** agrega qué hace la app y cómo trabajas.

## 4. Pruébala sin Google

```bash
cp .env.example .env            # y escribe un valor en DB_PASSWORD
docker compose up --build --detach
curl --retry 20 --retry-delay 2 --retry-all-errors http://localhost:8080/actuator/health
```

Las pruebas, cada bloque desde la raíz:

```bash
(cd backend && ./mvnw verify)
(cd mobile && npm ci --ignore-scripts && npm run typecheck && npm run lint && npm test)
scripts/check-api-client.sh
```

Haz commit de lo que cambiaste en el paso 3 y abre el primer pull request.

## 5. Configura GitHub

GitHub no copia nada de esto desde la plantilla. En un repositorio privado con el plan gratuito solo están disponibles las alertas de Dependabot y el tipo de *merge*:

- [ ] [Ruleset de `main`](../CONTRIBUTING.md#protection-of-main) con sus checks. Aparecen en la lista después de correr una vez.
- [ ] En **Settings > Advanced Security**: alertas de Dependabot, escaneo de secretos con bloqueo y reporte privado de vulnerabilidades.
- [ ] En **Settings > General**: solo *rebase merging*, para conservar los commits pequeños.
- [ ] En un repositorio público, CodeQL dejará una alerta sobre CSRF. [Lee por qué](../CONTRIBUTING.md#dependencies-and-security-scans) antes de descartarla.

## 6. Prueba el login en el iPhone

Google solo regresa a una dirección HTTPS o a `localhost`, y en el iPhone `localhost` es el propio teléfono. Por eso en local hace falta un túnel: una dirección HTTPS temporal que lleva a tu computadora. **Deja tu backend abierto a internet: ciérralo al terminar.**

Todo se hace en la carpeta de tu app, con tres terminales: el túnel, el backend y Expo. Git ignora los dos archivos `.env`.

1. Abre el túnel con `cloudflared tunnel --url http://localhost:8080` y copia la dirección que termina en `.trycloudflare.com`. No lo cierres hasta terminar, porque cada vez cambia. El plan gratuito de ngrok muestra una página intermedia que puede estorbar al login.
2. En [Google Auth Platform](https://console.cloud.google.com/auth/overview), crea un proyecto solo para esta app y completa su configuración inicial: nombre, correo de contacto y público *External*. Después, en **Clients**, crea un cliente de tipo *Web application*. Su dirección de regreso autorizada (*Authorized redirect URI*) es la del túnel más `/api/v1/auth/google/callback`, sin `/` al final. Deja abierta la ventana con el secreto: Google lo muestra una sola vez.
3. Completa `.env`, sin cambiar `DB_PASSWORD`:

   | Variable | Valor |
   |---|---|
   | `AUTH_GOOGLE_CLIENT_ID`, `AUTH_GOOGLE_CLIENT_SECRET` | Los del cliente |
   | `AUTH_GOOGLE_CALLBACK_URI` | La misma dirección de regreso del paso 2 |
   | `AUTH_APP_REDIRECT_URIS` | `exp://192.0.2.10:8081/--/auth`, con la IP de tu computadora en la red Wi-Fi. En Linux la da `ip route get 1.1.1.1`, después de `src`; en macOS, `ipconfig getifaddr en0`. Es la misma que muestra Expo al arrancar |
   | `AUTH_ALLOWED_EMAILS` | Tu correo de Google |

4. Crea `mobile/.env` con una sola línea: `EXPO_PUBLIC_API_URL=` y la dirección del túnel.
5. Aplica los cambios con `docker compose up --detach`; repítelo cada vez que edites `.env`. Abre la app con `cd mobile && npx expo start` y escanea el código QR. La primera vez, entra antes con `npx expo login`, con la misma cuenta que uses en Expo Go.
6. Comprueba esto en el iPhone:
   - [ ] Entras con un correo de la lista, y uno que no está ve «Esta cuenta no tiene acceso».
   - [ ] La app sigue abierta después de cerrarla y volver.
   - [ ] En Seguridad aparece tu sesión y puedes cerrar otra.
   - [ ] Borrar la cuenta pide entrar otra vez con Google.

Si algo falla:

| Qué ves | Causa probable |
|---|---|
| Google dice `redirect_uri_mismatch` | La dirección de Google y `AUTH_GOOGLE_CALLBACK_URI` no son idénticas, o esa variable falta en `.env` y se usa la de `localhost` |
| El navegador muestra un error 400 al empezar | `AUTH_APP_REDIRECT_URIS` no es idéntica a la dirección de la app: cambió la red, o falta una parte |
| El navegador muestra un error 503 al empezar | Faltan las variables de Google y el login está apagado |
| «Sin conexión con el servidor» | El túnel se cerró o cambió de dirección: actualiza `mobile/.env`, `.env` y el cliente de Google, ejecuta `docker compose up --detach` y reinicia Expo |
| El backend no arranca | Falta una variable o no es válida: el log dice cuál, sin repetir su valor |

## 7. Publícala

Con Render y Neon, sigue [Deployment](../CONTRIBUTING.md#deployment). En resumen:

1. Crea una base nueva en Neon, con un rol para migrar y otro, creado con SQL, para la app.
2. Crea el servicio en Render con `backend/Dockerfile` y haz que espere a los checks de GitHub. Su primer despliegue fallará, porque aún no tiene variables. Va antes que los secretos para que cada uno pase directo a Render, sin guardarse en una nota o un archivo.
3. Crea la [llave de firma](../CONTRIBUTING.md#signing-keys) en tu propia terminal, nunca dentro de una sesión de un agente, y pégala en Render.
4. Crea **otro** cliente de Google, solo para producción, con la dirección del servicio en su regreso. Pega su secreto en Render.
5. Carga las demás variables, despliega y abre la dirección del servicio más `/actuator/health`.
6. En `mobile/.env`, cambia `EXPO_PUBLIC_API_URL` por la dirección del servicio, reinicia Expo y repite en el iPhone la lista del paso 6.

No escribas la dirección del servicio en el repositorio.

## 8. Agrega tu primer módulo

Las pruebas te exigen casi todo; esta es la lista completa:

- [ ] Primero el contrato, `api/openapi.yaml`, y después el cliente con `scripts/check-api-client.sh`.
- [ ] Un paquete nuevo junto a `auth`, con [sus capas](../CONTRIBUTING.md#backend-structure). `auth` no puede depender de él.
- [ ] Una migración `V2__...sql`. No edites `V1` si alguna base ya la aplicó.
- [ ] Una columna `user_id` en cada tabla con datos personales, y todas las consultas filtradas por el usuario del token.
- [ ] Un ataque en `IsolationTests` por cada operación.
- [ ] El borrado de esos datos al recibir `UserDeletedEvent` ([ADR 0011](adr/0011-borrado-de-cuenta-entre-modulos.md)).
- [ ] El aviso de privacidad, con los datos nuevos, y el modelo de amenazas.
- [ ] La primera pantalla, en lugar de `mobile/src/home/HomeScreen.tsx`.

## Correcciones de la plantilla

**No llegan solas a tu app.** De vez en cuando revisa los [cambios de la plantilla](https://github.com/ahernandez986/expo-spring-login-template/commits/main) y copia los que te sirvan, primero los de seguridad.
