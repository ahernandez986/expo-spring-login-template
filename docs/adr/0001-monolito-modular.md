# ADR 0001: monolito modular

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

La plantilla es para apps que mantiene una persona, cuestan $0 y corren en el plan gratuito de Render: 512 MB de RAM, 0.1 CPU y un solo servicio que se duerme tras 15 minutos sin tráfico. La base es una sola instancia de Neon que se suspende tras 5 minutos sin actividad.

Aun así, el login y cada parte del negocio cambian a ritmos distintos. Si se mezclan, reutilizar o corregir el login obliga a tocar el resto.

## Decisión

Un solo backend desplegable, dividido en módulos con límites que se comprueban en las pruebas. La plantilla trae solo `auth`; cada app agrega los suyos.

- Spring Modulith verifica que un módulo solo use la API pública de otro y que no haya ciclos (`ModuleStructureTests`, `ArchitectureTests`).
- Ningún módulo puede abrirse con `@NamedInterface` ni con un `@ApplicationModule` abierto, porque eso ocultaría violaciones.
- Los módulos se comunican por eventos que llevan solo identificadores. Los eventos se guardan en la misma transacción que el cambio (outbox con `spring-modulith-starter-jdbc`) y se reprocesan al arrancar.
- Una sola base y un solo esquema. Cada módulo es dueño de sus tablas; las consultas a tablas ajenas se revisan a mano, porque las reglas no leen el SQL.

## Alternativas

- **Monolito sin módulos:** más rápido al inicio, pero sin límites comprobables. Separarlo después cuesta más que mantenerlo separado desde hoy.
- **Microservicios:** agregan red, despliegues y consistencia eventual, sin ninguna necesidad que lo justifique.
- **Un repositorio o proyecto Maven por módulo:** límites más duros, a cambio de versiones, builds y configuración repetidos. Spring Modulith da casi la misma garantía en un solo build.

## Consecuencias

- Un despliegue, una base y una sola transacción por caso de uso: sin transacciones distribuidas ni consistencia eventual entre servicios.
- Los límites se rompen con un commit si nadie mira, por eso las pruebas fallan ante cualquier violación.
- Un fallo grave en un módulo detiene toda la app. Es aceptable para una app pequeña.
- Si un módulo se separa algún día, ya tiene API pública y eventos propios.

## Cuándo revisarla

Si un módulo necesita escalar, desplegarse o fallar por separado de forma demostrable, evaluar separar solo ese módulo en un ADR.
