# Changelog

## [1.2.0](https://github.com/kazforge/jsonapi-java-spring/compare/v1.1.0...v1.2.0) (2027-01-01)

### Features

* **Springdoc integration:** Add the optional `jsonapi-java-springdoc` module for Spring Boot MVC. Generate OpenAPI 3.1 schemas and JSON:API media types for opted-in endpoints, including resource and collection responses, create and typed PATCH requests, and relationship linkage. Reuse named schema components and leave ordinary MVC endpoints unchanged. ([27043a4](https://github.com/kazforge/jsonapi-java-spring/commit/27043a474ef5080980d99f74b7f31c298555cb07), [a918a2e](https://github.com/kazforge/jsonapi-java-spring/commit/a918a2ef7ae2bca48c8bd64e25c24c96b9d49666))
* **Parameters and responses:** Describe supported JSON:API query and implicit path parameters, resource ID metadata and links, and include an example for each generated protocol error. Retain response query documentation when request mapping is unavailable. ([59cd40e](https://github.com/kazforge/jsonapi-java-spring/commit/59cd40e47f6d73fce6d20f8ae28602017a629981), [4514d71](https://github.com/kazforge/jsonapi-java-spring/commit/4514d71d87d41fd0dd41a395870bae41ff245af3), [2ccdfc7](https://github.com/kazforge/jsonapi-java-spring/commit/2ccdfc7dbf9900c608e60f0d21fa00e290ff8e0c), [c2ce1dc](https://github.com/kazforge/jsonapi-java-spring/commit/c2ce1dce168d5723040a4030149703c3bc75e566), [37b9c88](https://github.com/kazforge/jsonapi-java-spring/commit/37b9c88b0f87a928800b65cc4f596b51c923047a), [b603c2d](https://github.com/kazforge/jsonapi-java-spring/commit/b603c2ddf6a350ace19aac003b9e09246aab73f4))
* **PATCH and validation schemas:** Describe nested presence fields and preserve supported Jakarta Validation constraints on collection items and nested values. ([4c809ee](https://github.com/kazforge/jsonapi-java-spring/commit/4c809eed26ce7b60ba62e015e2c779db3702c38d), [5b36a31](https://github.com/kazforge/jsonapi-java-spring/commit/5b36a3145f9f0c325770bc69f694991bf20e65cb), [686ae35](https://github.com/kazforge/jsonapi-java-spring/commit/686ae350e20516127cef3d5dc10bbcb49326932d), [bf8732b](https://github.com/kazforge/jsonapi-java-spring/commit/bf8732bacc6405fed39ec3b9d884257ffbc6d738))
* **WebMVC:** Support relationship links in document responses. ([108ce6a](https://github.com/kazforge/jsonapi-java-spring/commit/108ce6a4434b70c171240194549cd4c2abcdd884))

### Bug Fixes

* Support deserialization-only PATCH attributes and reject supplied read-only attributes, relationship linkage and metadata with HTTP 400 and precise source pointers. Invalid DTO declarations remain server errors. ([dc4cd49](https://github.com/kazforge/jsonapi-java-spring/commit/dc4cd497217e6439f739b33c10db4fb3adf73c45), [934cdab](https://github.com/kazforge/jsonapi-java-spring/commit/934cdab829de795adf03d8c86c83b4a8308ea82f))
* Reject wildcard PATCH types nested in generic arrays. ([686da3b](https://github.com/kazforge/jsonapi-java-spring/commit/686da3b35b3da2088de5076fd0dead2f9ef190b2))
* Return a client error for over-depth document reads and treat input stream failures as server errors rather than malformed JSON. ([bdbfd0d](https://github.com/kazforge/jsonapi-java-spring/commit/bdbfd0d6d39a63f2009b2b1cf1af2869cf6ee5be), [f898047](https://github.com/kazforge/jsonapi-java-spring/commit/f8980471a4abeea66031e27ecc7c247f95179670))

### Compatibility

* Adopt Core 1.3.1.
* Default the starter to Spring Boot 4.1.4 for patched Tomcat while retaining the supported minimum of Boot 4.1.2. ([7d27997](https://github.com/kazforge/jsonapi-java-spring/commit/7d27997abec73648e8bd41a076df7b21768610cc))

## [1.1.0](https://github.com/kazforge/jsonapi-java-spring/compare/v1.0.0...v1.1.0) (2026-12-12)


### Features

* **patch:** bind ordinary and mixed DTOs with Core 1.1.0 ([b56c44c](https://github.com/kazforge/jsonapi-java-spring/commit/b56c44c1f94f36a9925faa15b501d0a7da9b4b40))
* **patch:** support application-defined presence wrappers ([028c7b9](https://github.com/kazforge/jsonapi-java-spring/commit/028c7b96642a5937efc7a9aaeee52e5deb97169c))

## [1.0.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.11.1...v1.0.0) (2026-12-08)


### Chores

* **release:** prepare Spring 1.0.0 ([e855eb2](https://github.com/kazforge/jsonapi-java-spring/commit/e855eb2286d0936654c9f44ec2a0944a94398dd7))

## [0.11.1](https://github.com/kazforge/jsonapi-java-spring/compare/v0.11.0...v0.11.1) (2026-12-06)


### Bug Fixes

* **webmvc:** validate representation before mutations ([00b13ad](https://github.com/kazforge/jsonapi-java-spring/commit/00b13ad50b8edb1eb731dfa656e73f3308fcbd6b))

## [0.11.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.10.0...v0.11.0) (2026-12-04)


### Features

* **webmvc:** support typed resource references ([721e8df](https://github.com/kazforge/jsonapi-java-spring/commit/721e8df38ec5278b88273ed21a133b21b0224990))

## [0.10.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.9.0...v0.10.0) (2026-12-01)


### Features

* **webmvc:** let create endpoints reject client-generated IDs ([56d66e6](https://github.com/kazforge/jsonapi-java-spring/commit/56d66e6954166c6d2f3d9cee9e85893e0674e989))


### Bug Fixes

* **webmvc:** support identifier-free create DTOs ([e61b2aa](https://github.com/kazforge/jsonapi-java-spring/commit/e61b2aa86ab311149ee27eabd4ef00c75be009b3))

## [0.9.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.8.0...v0.9.0) (2026-11-29)


### Features

* **webmvc:** render standard MVC errors as JSON:API ([4a87706](https://github.com/kazforge/jsonapi-java-spring/commit/4a87706ecfc0b43f4234d71a12c4e0217c61291c))

## [0.8.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.7.0...v0.8.0) (2026-11-28)


### Features

* **webmvc:** support typed nullable resource responses ([a7d20ae](https://github.com/kazforge/jsonapi-java-spring/commit/a7d20aeb93148163312344711d12faba90581531))

## [0.7.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.6.0...v0.7.0) (2026-11-27)


### Features

* **boot:** auto-configure JSON:API for servlet MVC applications ([0754337](https://github.com/kazforge/jsonapi-java-spring/commit/0754337efd70926f607de976a44aef0f87b76894))

## [0.6.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.5.0...v0.6.0) (2026-11-25)


### Features

* **webmvc:** bind typed query DTOs from the parsed request ([a0031f4](https://github.com/kazforge/jsonapi-java-spring/commit/a0031f4463e8d4db2e00f2810e22c667e703843f))

## [0.5.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.4.0...v0.5.0) (2026-11-24)


### Features

* **webmvc:** bind relationship linkage endpoints ([a3278d1](https://github.com/kazforge/jsonapi-java-spring/commit/a3278d150c021ad3fb8c1d5001756c456bf1ed00))

## [0.4.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.3.0...v0.4.0) (2026-11-23)


### Features

* **webmvc:** translate resource body validation errors ([adda9ec](https://github.com/kazforge/jsonapi-java-spring/commit/adda9ec7f7ed3da930bb58957960dffa56802378))

## [0.3.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.2.0...v0.3.0) (2026-11-16)


### Features

* **webmvc:** add application error responses ([edccb40](https://github.com/kazforge/jsonapi-java-spring/commit/edccb40fd913d9cb0e1ad05f16696953c26aaebf))

## [0.2.0](https://github.com/kazforge/jsonapi-java-spring/compare/v0.1.0...v0.2.0) (2026-11-04)

### Features

* **webmvc:** add presence-aware resource PATCH binding ([bb1d5a1](https://github.com/kazforge/jsonapi-java-spring/commit/bb1d5a15a8f4ebe0257022977f09915e928675ea))

Resource PATCH endpoints can now bind typed `PatchPresence<T>` DTOs or explicit
`PatchCommand<T>` values. The adapter validates resource identity against the endpoint;
applications still own authorization and applying changes.

## 0.1.0 (2026-10-18)

First public release of **jsonapi-java-spring**, the opt-in JSON:API 1.1
WebMVC companion to [jsonapi-java](https://github.com/kazforge/jsonapi-java).

This is a pre-1.0 release intended for early real-world use and feedback.
The public API may evolve before 1.0; minor releases may introduce breaking
changes, while patch releases do not.

### Highlights

- **Opt-in JSON:API endpoints:** `@JsonApiEndpoint` adds JSON:API media
  negotiation, including 406/415 handling and `Vary: Accept`, without
  changing ordinary Spring MVC handlers.
- **Resource DTOs:** Bind JSON:API POST create requests, including resources
  without client-supplied IDs, and write single resources or collections
  through standard Spring MVC controllers.
- **Request and query context:** Access operation-aware request/query
  information and forward representation choices to Core. Applications
  remain responsible for executing queries and selecting data.
- **Protocol errors:** Translate known request, query and input failures
  into safe JSON:API error documents.
- **Jackson-neutral integration:** The WebMVC adapter accepts an
  application-provided `JsonApi` runtime. A tested Jackson 3 consumer
  demonstrates explicit wiring.

### Compatibility

- Java 21+, Spring Framework 7.0.x (minimum 7.0.9), Jakarta Servlet 6.1.
- Spring artifact: `com.kazforge:jsonapi-java-spring-webmvc:0.1.0`.
- Neutral Core API/query baseline: `0.4.0`, brought in transitively.
  Applications add their JSON runtime separately (verified with
  `jsonapi-java-jackson3:0.4.0`).
- Spring and Core have independent versions and release lifecycles.

There is no migration from an earlier public Spring release. Spring Boot
auto-configuration, WebFlux, built-in PATCH or relationship-linkage binding,
application/domain-error conveniences and persistence are not part of 0.1.0.

See the [WebMVC guide](https://github.com/kazforge/jsonapi-java-spring/blob/v0.1.0/docs/site/index.md)
for setup and an example.
