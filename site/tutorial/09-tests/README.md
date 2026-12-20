# 09-tests

Desde la raíz de Kore, con JDK 17 y el SDK Android configurado:

```sh
./gradlew -p site/tutorial/09-tests -Pkore.ios=false :app:run
./gradlew -p site/tutorial/09-tests -Pkore.ios=false :app:test
```

Los tests JVM ejecutan el despacho generado y comprueban la navegación con Compose sin abrir ventanas. Para exportar los datos
del sitio, corre `npm run record -- 09-tests` desde `site/`.
