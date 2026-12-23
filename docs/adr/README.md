# Registros de decisiones de arquitectura (ADR)

Cada ADR explica una decisión que cuesta revertir: el contexto, lo que se decidió, las alternativas y sus consecuencias. Vienen del login de [Control de Gastos](https://github.com/ahernandez986/control-de-gastos/tree/507fe15/docs/adr) y conservan su número; el 0003 trataba solo de aquella app.

| ADR | Decisión | Estado |
|---|---|---|
| [0001](0001-monolito-modular.md) | Monolito modular con Spring Modulith | Aceptado |
| [0002](0002-arquitectura-hexagonal.md) | Arquitectura hexagonal dentro de cada módulo | Aceptado |
| [0004](0004-emision-propia-de-tokens.md) | Emisión propia de tokens con Spring Security | Aceptado |
| [0005](0005-llaves-es256-y-rotacion.md) | Llaves ES256 en un JWK Set y su rotación | Aceptado |
| [0006](0006-reautenticacion.md) | Reautenticación con una sesión efímera de iOS | Aceptado |
| [0007](0007-limites-en-memoria.md) | Límites de intentos en memoria | Aceptado |
| [0008](0008-revocacion-en-memoria.md) | Revocación inmediata con una lista en memoria | Aceptado |
| [0009](0009-purga-sin-sondeo.md) | Purga de datos vencidos sin sondeo | Aceptado |
| [0010](0010-navegacion-con-expo-router.md) | Navegación con Expo Router | Aceptado |
| [0011](0011-borrado-de-cuenta-entre-modulos.md) | Borrado de cuenta entre módulos con un evento | Aceptado |
| [0012](0012-indices-de-auth.md) | Índices de las tablas de `auth` | Aceptado |
| [0013](0013-valores-propios-de-cada-app.md) | Valores propios de cada app en la configuración | Aceptado |

## Cómo escribir uno

1. Copia la estructura de un ADR existente con el siguiente número libre.
2. Usa el estado **Propuesto** mientras se discute en su PR, y **Aceptado** al fusionarlo.
3. Un ADR aceptado no se edita: si la decisión cambia, escribe otro que lo **reemplace** y enlázalos.

Una regla de ArchUnit que estorba se cambia con un ADR, nunca desactivándola.
