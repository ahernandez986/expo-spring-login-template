# Expo and Spring login template

A template for apps with [Expo](https://expo.dev/) and [Spring Boot](https://spring.io/projects/spring-boot) where only authorized people can sign in with Google.

It is a starting point, not a library: each app gets its own copy, and changes it as it needs.

**What it brings:** login with Google for a list of emails, sessions that can be seen and closed, a privacy notice that people accept, and account deletion after signing in again. Tests, CI and security scans come with it.

**To start an app,** choose **Use this template** and follow the [guide](docs/crear-una-app.md), in Spanish.

**Tested** with a trial app that followed only the guide, with a real login from an iPhone against a local backend. Publishing a new app on Render and Neon has not been tried yet.

It comes from the login of [Control de Gastos](https://github.com/ahernandez986/control-de-gastos/tree/507fe15), commit `507fe15`, just after version 0.17.0, without its history, its demo or its business modules.

Before using it, read the [threat model](docs/threat-model.md): it lists what the login protects, and the risks that each app must accept or change. [SECURITY.md](SECURITY.md) explains how to report a vulnerability.

## License

[MIT](LICENSE)
