# ADR 0005: llaves ES256 y su rotación

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

La especificación pide firmar con ES256, publicar la llave pública en `/.well-known/jwks.json` con su `kid` y rotar sin cerrar sesiones. Falta decidir dónde viven las llaves, cómo se cambian y qué se hace si una se filtra. El plan gratuito de Render no incluye un almacén de llaves, y el repositorio es público.

## Decisión

**Dónde viven.** Un JWK Set en una variable de entorno secreta de Render. Contiene:

- **una llave activa**, con su parte privada, que firma;
- **cero o más llaves de solo verificación**, sin parte privada, que aceptan tokens ya emitidos.

No se usa un Secret File de Render, porque también se copia al contexto de compilación de Docker. En producción, el backend no arranca si falta la llave o el conjunto es inválido. En local y en CI genera una temporal, y solo si `AUTH_TEMPORARY_KEY_ALLOWED` lo permite; está apagada por defecto.

**Cómo se valida.** El `kid` solo elige entre las llaves configuradas. Nunca se descarga una llave ni se acepta una incluida en el token.

- Solo se acepta ES256. Se rechazan `none`, HS256 firmado con la llave pública, RS256 y cualquier otro algoritmo.
- Un `kid` desconocido o ausente se rechaza.
- `iss`, `aud`, `exp` y `nbf` son obligatorios y se comprueban, con **30 segundos** de tolerancia de reloj. Los tokens demo no tienen tolerancia ([ADR 0004](0004-emision-propia-de-tokens.md)).
- Los validadores se declaran de forma explícita, porque los de Spring Security usan 60 segundos, aceptan un token sin `exp` o sin `nbf` y no comprueban `aud` si no se configura. Hay una prueba por cada dato ausente.

**Rotación normal**, una vez al año:

1. Generar una llave nueva con otro `kid`.
2. Cambiar la variable: la nueva queda activa y la anterior pasa a solo verificación, sin su parte privada.
3. Desplegar. Los tokens anteriores siguen sirviendo hasta vencer.
4. Pasados al menos 16 minutos desde que se detuvo la versión anterior, quitar la llave vieja.

**Rotación de emergencia**, si la llave privada pudo filtrarse: se cambia la llave y **no** se conserva la anterior. Los tokens de acceso firmados con ella dejan de servir en cuanto se despliega y se detiene la versión anterior. Los de renovación no dependen de esa llave, así que las sesiones legítimas siguen: la app recibe un 401 y renueva.

Si la filtración vino del entorno o del proceso de Render, o no se conoce su origen, los demás secretos también quedaron expuestos, y una llave nueva se filtraría otra vez. Por eso, en este orden:

1. Se suspende el servicio y se cierra la entrada: la cuenta y las claves de Render, o el fallo de código.
2. Se cambian las dos contraseñas de Neon y se reinicia su cómputo, porque cambiar una contraseña no cierra las conexiones abiertas.
3. Se comparan tablas, triggers, funciones y permisos con las migraciones. Las sesiones **no** se conservan, porque con acceso a la base alguien pudo crear una propia: se borran todas las sesiones, tokens de renovación, códigos, solicitudes y permisos, y se revisan los usuarios y sus identidades.
4. Se cambian el secreto del cliente de Google y la llave, y se reanuda el servicio. Todos entran de nuevo.

## Alternativas

- **HS256 con un secreto compartido:** más simple, pero quien verifica también puede firmar, y no permite publicar llaves.
- **RS256:** compatible con todo, pero con llaves y firmas más grandes. Firmar también cuesta más, y hay 0.1 CPU.
- **EdDSA:** buena opción técnica, con menos soporte en herramientas. DPoP también puede usar P-256, la misma curva de ES256.
- **Llaves en la base:** permite rotar sin desplegar, pero pone la llave privada en los respaldos de Neon y obliga a cifrarla con otro secreto.
- **Un servicio de llaves (KMS):** la mejor protección, porque la llave nunca sale de él. Exige una cuenta con facturación y una llamada de red por firma.

## Consecuencias

- Rotar requiere un despliegue. Es aceptable una vez al año y en una emergencia.
- Quien ejecute código en el proceso puede leer la llave privada y firmar tokens de cualquier usuario. La respuesta es la rotación de emergencia.
- La llave se genera fuera del chat y del repositorio, y no se imprime en logs. gitleaks revisa cada push.
- Una prueba comprueba que el JWKS público no contiene el campo privado `d`.

## Cuándo revisarla

Si el proyecto pasa a un hosting con KMS incluido, o si otro servicio necesita verificar estos tokens.
