# Guía interactiva de Kore

Sitio en español para aprender Kore construyendo una app de tareas con Compose Desktop. Usa Astro, Starlight,
MDX y Expressive Code. La instalación y la compatibilidad de Kore se documentan en el [README del repo](../README.md).

## Correrlo

Usa Node 24, la misma versión que en CI.

```sh
cd site
npm install
npm run dev
```

Abre <http://localhost:4321/kore/>. La [muestra](http://localhost:4321/kore/muestra/) es un borrador que puedes abrir
en desarrollo. El build de producción la excluye.

| Comando | Qué hace |
|---|---|
| `npm run dev` | Sirve el sitio con recarga local. |
| `npm run build` | Escribe `dist/` y valida enlaces internos y anclas. |
| `npm run record [paso]` | Ejecuta pruebas JVM y actualiza grabaciones y muestras KSP. |
| `npm run verify [paso]` | Repite el flujo en un directorio temporal y compara con lo versionado. |
| `npm run diagnostics` | Regenera el catálogo a partir de la sección «Errores» de [doc/procesador.md](../doc/procesador.md). |
| `npm run diagnostics -- --check` | Falla si el catálogo versionado difiere de la documentación. |
| `npm test` | Prueba la búsqueda del catálogo con mensajes del procesador. |
| `npm run preview` | Sirve el build de producción en local, bajo `/kore/`. |

Versiona `package-lock.json` al generarlo o actualizar dependencias. Con el lockfile presente, usa `npm ci`
para reproducir la instalación de CI.

## Cómo está organizado

- `astro.config.mjs` configura Starlight, el menú, el idioma y la base `/kore/`.
- `ec.config.mjs` configura los bloques de código, la numeración y las secciones plegables.
- `src/content/docs/` contiene la portada, el índice del tutorial y la muestra. Starlight sirve el 404
  y su texto se configura en `src/content/i18n/es.json`.
- `src/data/diagnostics.json` contiene el catálogo generado. Al cambiar las tablas o sus notas en `doc/procesador.md`,
  corre `npm run diagnostics` y versiona el JSON junto con el documento.
- `src/styles/theme.css` y `src/assets/` contienen el tema y las variantes del isotipo.
- `src/data/tutorial-steps.mjs` fija el orden de los 13 pasos.
- `tutorial/<paso>/` contiene cada proyecto Gradle. La muestra usa el paso 02.
- [src/components/README.md](src/components/README.md) describe los componentes y la ubicación de los archivos KSP.

## Agregar una página

1. Crea un `.mdx` en `src/content/docs/` con `title` y `description` en el frontmatter.
2. Añádelo al menú en `astro.config.mjs` cuando esté listo. Para un paso, usa el slug del índice en
   `src/data/tutorial-steps.mjs` y coloca el MDX en `src/content/docs/tutorial/`.
3. Escribe enlaces internos con la base y la barra final, por ejemplo `/kore/tutorial/`.
4. Corre `npm run build` para comprobar las rutas y las anclas.

## Agregar o cambiar un paso

1. Usa el slug del índice para el proyecto y el MDX. Copia los settings de un paso piloto para incluir el checkout,
   el plugin y el catálogo. Conserva `:app` como punto de entrada. Si ya usas varios módulos, las dependencias
   entre ellos se resuelven con el prefijo del proyecto actual.
2. Escribe los tests en el módulo que contiene cada ViewModel. Usa `runKoreTest`, el despacho interno de KSP
   y un solo colector de efectos por ViewModel. Proyecta valores JSON explícitos y conserva los ids de escenarios
   y eventos en las revisiones. En las pruebas con tiempo virtual, captura los puntos intermedios antes de avanzar
   el reloj. El grabador compartido vive en `tutorial/recorder/`. Mantén una sola prueba escritora por paso y
   reúne en ella los escenarios antes de exportar.
3. Declara el módulo que escribe el JSON y los archivos KSP que quieres publicar en
   `src/data/tutorial-recordings.mjs`. Incluye cada dispatcher observado. Las ramas generadas se cotejan con la
   acción de cada intent grabado, incluidos los intents que comparten acción.
4. Desde la raíz, ejecuta el comando del README del paso. Desde `site/`, corre `npm run record -- <paso>` y revisa
   los cambios en `src/data/recordings/` y `src/data/generated/`. Versiona ambos. Valida con
   `npm run verify -- <paso>` y `npm run build`.
5. En el MDX, referencia los archivos del proyecto con `TutorialCode` o `TutorialDiff` y documenta cómo probar
   el paso con `Checkpoint`. Si `MviTimeline` selecciona eventos, usa sus ids del JSON. Agrega la página al menú
   con su entrada en `src/data/tutorial-steps.mjs`, que también alimenta el menú.

`./gradlew tutorialTest -Pkore.tutorial=true -Pkore.ios=false` incluye los proyectos del tutorial y corre sus
pruebas JVM en un solo build. Puedes agregar `-Pkore.tutorial.step=<paso>` para ejecutar uno. Los scripts graban
desde este modo, porque la ruta Gradle del módulo forma parte de la salida de KSP. Las ejecuciones con `-p`
compilan y prueban el mismo código con rutas cortas, como `:app`.

## Revisar el build

Corre `npm run diagnostics -- --check`, `npm test`, `npm run build` y `npm run preview`. Abre
<http://localhost:4321/kore/> para probar la búsqueda de Starlight, cuyo índice se genera durante el build.
En móvil revisa el menú lateral y las tablas anchas. Prueba el foco y el contraste en los dos temas y activa
la preferencia de movimiento reducido. Un enlace a un diagnóstico debe llevar a su mensaje y una URL
inexistente debe mostrar el 404 de Starlight.

## Despliegue

El [workflow de Pages](../.github/workflows/pages.yml) verifica el tutorial y el catálogo y construye el sitio en cada PR, en cada push a `main` y
en ejecuciones manuales. Sube `site/dist` como artefacto de Pages. En `main` despliega al entorno `github-pages`
solo si la variable del repo `KORE_PAGES` vale `true`. Para activarlo, en *Settings → Pages → Build and
deployment* la fuente tiene que ser **GitHub Actions**, y en *Settings → Secrets and variables → Actions →
Variables* se crea `KORE_PAGES` con `true`.
El plan reserva esa activación para el cierre de la fase 4.
