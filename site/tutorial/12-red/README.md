# 12-red

El proyecto registra el cliente Ktor con `@HttpClientInstance` y genera la
implementación de `TasksRemoteDS`. El servidor local permite ejecutar la app y
los tests comprueban el contrato HTTP con `fakeHttpClient`.

Desde la raíz de Kore, con JDK 17 y el SDK Android configurado:

```sh
./gradlew -p site/tutorial/12-red -Pkore.ios=false :app:run
./gradlew -p site/tutorial/12-red -Pkore.ios=false :app:test
```

Los tests JVM ejecutan el despacho generado sin abrir ventanas. Para exportar los datos
del sitio, corre `npm run record -- 12-red` desde `site/`.
