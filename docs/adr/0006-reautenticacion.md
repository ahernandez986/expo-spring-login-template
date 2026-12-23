# ADR 0006: reautenticación con una sesión efímera

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

Borrar la cuenta exige un login reciente, para que alguien con el teléfono desbloqueado o un token robado no pueda hacerlo.

El problema es forzar ese login. Google solo documenta `none`, `consent` y `select_account` en [`prompt`](https://developers.google.com/identity/openid-connect/openid-connect), no menciona `max_age`, y `auth_time` exige pedirlo y activarlo en la consola. Si Safari ya tiene una sesión de Google, un login normal termina sin pedir nada.

Se probó en un iPhone con Expo Go:

- con una sesión efímera de iOS, Google pidió correo y contraseña en los cuatro intentos;
- sin ella, entró sin pedir la contraseña;
- `auth_time` nunca llegó.

## Decisión

**Opción A: sesión efímera y login completo con Google.**

1. La app, con su sesión vigente, pide empezar la reautenticación y envía un reto PKCE nuevo.
2. El backend guarda una solicitud ligada al usuario, a la sesión y a ese reto. Su `nonce` propio se crea cuando el navegador abre la solicitud, y la base guarda solo su hash.
3. La app abre el login con `openAuthSessionAsync` y `preferEphemeralSession`, que no comparte cookies con Safari.
4. El backend acepta el ID token solo si el `nonce` es el de esa solicitud, el `sub` de Google es el del usuario de la sesión y el `iat` es de hace menos de 5 minutos.
5. El backend regresa a la dirección exacta de la app con un código de un solo uso, de 60 segundos. Ese código **no es el permiso** y el login por sí solo no activa nada.
6. La app canjea el código con el token de acceso de la misma sesión y el verificador PKCE de esa solicitud. Solo entonces existe el permiso: de **un solo uso**, vigente 5 minutos, y solo para ese usuario y esa sesión.

El paso 6 evita un ataque: quien robe un token de acceso podría empezar la solicitud y mandarle el enlace a la víctima. Si ella lo completa, el código llega a la app de su teléfono, que no puede canjearlo porque no tiene el verificador. El atacante tiene la sesión y el verificador, pero no el código. **La defensa es que el código solo regresa a la app legítima**, y con `exp://` eso no está garantizado: ver [RA-01](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-01-regreso-del-login-por-exp-en-producción).

La solicitud vale 10 minutos, desde que se pide hasta que Google regresa, igual que un login, y se abre una sola vez. La solicitud y el permiso se guardan en la base, sin el correo ni el ID token. El `iat` y el permiso tienen cada uno su plazo, así que entre el login y la acción pueden pasar unos 10 minutos como máximo.

**La lista de correos autorizados no se revisa aquí.** A quien se le retiró el correo todavía puede reautenticarse y borrar su cuenta mientras su token siga vigente. Solo elimina sus datos, y no obtiene otra sesión.

Cada paso comprueba en la base que la sesión siga abierta y la bloquea antes de tocar lo que depende de ella, en el mismo orden que la purga ([ADR 0009](0009-purga-sin-sondeo.md)). Abrir la solicitud en el navegador solo lo comprueba, porque el regreso de Google lo vuelve a revisar. Un código canjeado desde otra sesión no se gasta; un verificador incorrecto sí lo gasta.

Otro `sub`, un `nonce` distinto, un permiso vencido o un login cancelado no cambian nada. No se depende de `auth_time`. El `iat` por sí solo no prueba un login nuevo, porque Google lo pone al emitir el token; lo que obligó a entrar de nuevo en la prueba fue la sesión efímera.

## Alternativas

- **Opción C, el respaldo si la prueba fallaba:** no fue necesaria. Se retoma si iOS o Google cambian este comportamiento.
- **Confiar en `prompt=login` o `max_age`:** Google no los documenta, así que podrían ignorarse sin aviso.
- **Exigir `auth_time`:** sería la prueba correcta, pero no llegó en ningún intento.
- **Face ID en la app:** cómodo, pero lo comprueba el teléfono. El backend tendría que creerle a la app, y quien tenga el token puede llamar a la API sin ella.
- **Contraseña o código propio:** contradice la decisión de no guardar contraseñas.

## Consecuencias

- El usuario escribe sus credenciales de Google, o deja que el Llavero las llene, en acciones que casi nunca hace.
- **El backend no puede probar que la contraseña se escribió de nuevo.** La sesión efímera la abre la app, y un cliente modificado podría omitirla. Se acepta como [RA-04](https://github.com/ahernandez986/control-de-gastos/blob/507fe15/docs/threat-model.md#ra-04-el-backend-no-puede-probar-que-la-contraseña-se-escribió-de-nuevo). Aun así, quien solo robe un token no puede completar el login de Google con el mismo `sub`. Para aprovechar el que complete la víctima le falta el código, salvo en el caso que describe RA-01.
- El demo no reautentica: no tiene cuenta de Google ni ofrece borrar la cuenta.
- La reautenticación depende de un comportamiento de iOS que las pruebas automáticas no ven. Se repite a mano en cada app nueva y al cambiar de versión de Expo SDK.

## Cuándo revisarla

Si Google empieza a entregar `auth_time`, exigirlo cerraría RA-04. También al tener compilación nativa.
