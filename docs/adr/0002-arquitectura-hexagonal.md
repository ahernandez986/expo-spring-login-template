# ADR 0002: arquitectura hexagonal dentro de cada módulo

- **Estado:** aceptado
- **Fecha:** 21 de diciembre de 2026

## Contexto

Las reglas del login y las de cada app son de dominio. Deben probarse rápido y sin base de datos, y no deben cambiar cuando cambie Spring, JPA u otro proveedor.

## Decisión

Cada módulo usa estos paquetes, y `ArchitectureTests` falla si una clase rompe las reglas:

| Paquete | Contenido | Puede usar |
|---|---|---|
| `<módulo>` | API pública para otros módulos | Java, dominio, aplicación, SLF4J, estereotipos, transacciones y eventos de Spring, y Spring Modulith |
| `<módulo>.domain` | Reglas de negocio | Solo Java, sin red ni archivos, y su propio dominio |
| `<módulo>.application` | Casos de uso y puertos | Lo mismo que la API pública |
| `<módulo>.adapter` | Web y otra tecnología | Todo, menos acceso a la base |
| `<módulo>.adapter.persistence` | Acceso a la base | JPA, JDBC y Flyway |

Las reglas del dominio, la aplicación y la API pública son listas de lo permitido: una tecnología nueva falla ahí hasta que alguien decida dónde va. Las de los adaptadores, en cambio, solo prohíben: impiden el acceso a la base fuera de `adapter.persistence` con una lista de librerías conocidas, así que una librería de base de datos nueva debe agregarse a esa lista. Los puertos usan tipos propios de paginación, no los de Spring Data. Los eventos son `record` con campos `UUID`, para que ningún dato personal quede en el outbox ni en los logs.

## Alternativas

- **Capas clásicas** (controlador, servicio, repositorio): menos clases, pero el dominio termina dependiendo de las entidades JPA.
- **Hexagonal sin pruebas de arquitectura:** igual de limpia el primer día, pero nada impide que se degrade.
- **Clean Architecture con más capas:** más ceremonia de la que necesita un proyecto de una persona.

## Consecuencias

- El dominio se prueba con JUnit puro, en milisegundos. El umbral de cobertura del 80% aplica solo a `domain` y `application` ([CONTRIBUTING.md](../../CONTRIBUTING.md#quality-gates)).
- Hay que mapear entre entidades JPA y objetos de dominio. Es el costo aceptado.
- Cambiar de proveedor o de base afecta solo a un adaptador.
- Las reglas no ven qué tablas nombra una consulta SQL ni la lógica que alguien ponga en la API pública: eso se revisa en cada PR.
