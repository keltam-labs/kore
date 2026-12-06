# 08-senales

Desde la raíz de Kore, con JDK 17 y el SDK Android configurado:

```sh
./gradlew -p site/tutorial/08-senales -Pkore.ios=false :app:run
./gradlew -p site/tutorial/08-senales -Pkore.ios=false :app:test
```

Los tests JVM ejecutan el despacho generado sin abrir ventanas. Para exportar los datos
del sitio, corre `npm run record -- 08-senales` desde `site/`.
