Test-only TLS material, generated with openssl, 100-year validity. Not used by any runtime configuration.
The CA private keys were deleted after signing.

- `test-*`, `garbage.pem`: GrpcConfigTlsTest (2026-10-02).
- `layers*`, `unknown*`: GrpcClientTlsTest and LayeredGrpcMutualTlsTest (2026-12-26). `layers` is valid for
  `localhost`, `layers-other-host` is signed by the same CA for another name, and `unknown` is signed by a CA
  the clients do not trust.
