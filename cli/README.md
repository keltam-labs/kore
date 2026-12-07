# CLI de Kore

Requiere Go 1.26. Desde `cli/`, ejecuta `go install ./cmd/kore` o `go build -o kore ./cmd/kore`. Las plantillas
y el wrapper de Gradle se incluyen en el binario.

```sh
kore init Notas --package com.ejemplo.notas
cd Notas
kore new feature perfil
kore new screen perfil Detalle --description "Muestra el perfil"
kore new usecase perfil Guardar --params --result
kore new repository perfil Perfil
kore new datasource perfil Cache --local
kore new api perfil Perfil
kore new test perfil DetalleViewModel --force
```

`init` usa el nombre del proyecto como directorio. `--dir` permite indicar la ruta exacta de destino.
`kore init` usa la versión de la CLI como versión de Kore, salvo que indiques `--kore-version`.
`--web` agrega JS y Wasm. Para probar un Kore publicado con `./gradlew publishToMavenLocal`, usa
`kore init … --kore-version 0.0.0-local --maven-local`. Con `--maven-local` se omite el workflow de CI.

`--dry-run` muestra el plan. `--json` devuelve `created`, `modified` y `next`, y envía los errores
a stderr como `{"error":"…"}`. `--force` autoriza reemplazar archivos generados, así que revisa el
plan antes de usarlo en archivos que ya editaste. `kore new` localiza el proyecto desde cualquier
subdirectorio mediante `kore.json`. `new feature` exige un nombre que todavía no tenga directorio
ni registros en el proyecto, incluso con `--force`.

Si falla una escritura y Kore detecta cambios ajenos al intentar revertirla, el error enumera las
rutas que dejó intactas. Con `--json`, también aparecen en la lista `rollbackSkipped`.

`new test` regenera el test de un componente generado. Para una clase propia con una anotación
compatible, deja un test ignorado con los pasos correspondientes al tipo. Completa el escenario
con las dependencias de tu clase y quita `@Ignore`. Consulta `kore --help` para ver todos los comandos.
