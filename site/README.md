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
| `npm run preview` | Sirve el build de producción en local, bajo `/kore/`. |

Versiona `package-lock.json` al generarlo o actualizar dependencias. Con el lockfile presente, usa `npm ci`
para reproducir la instalación de CI.

## Cómo está organizado

- `astro.config.mjs` configura Starlight, el menú, el idioma y la base `/kore/`.
- `ec.config.mjs` configura los bloques de código, la numeración y las secciones plegables.
- `src/content/docs/` contiene la portada, el índice del tutorial, el 404 y la muestra.
- `src/styles/theme.css` y `src/assets/` contienen el tema y las variantes del isotipo.
- `src/data/tutorial-steps.mjs` fija el orden de los 13 pasos.
- `tutorial/<paso>/` contiene el proyecto de cada paso. `00-muestra` sirve para revisar los componentes y queda
  pendiente de compilar y ejecutar con Gradle.
- [src/components/README.md](src/components/README.md) describe los componentes y la ubicación de los archivos KSP.

## Agregar una página

1. Crea un `.mdx` en `src/content/docs/` con `title` y `description` en el frontmatter.
2. Añádelo al menú en `astro.config.mjs` cuando esté listo. Para un paso, usa el slug del índice en
   `src/data/tutorial-steps.mjs` y coloca el MDX en `src/content/docs/tutorial/`.
3. Escribe enlaces internos con la base y la barra final, por ejemplo `/kore/tutorial/`.
4. Corre `npm run build` para comprobar las rutas y las anclas.

## Despliegue

El [workflow de Pages](../.github/workflows/pages.yml) construye el sitio en cada PR, en cada push a `main` y
en ejecuciones manuales, y sube `site/dist` como artefacto de Pages. En `main` despliega al entorno `github-pages`
solo si la variable del repo `KORE_PAGES` vale `true`. Para activarlo, en *Settings → Pages → Build and
deployment* la fuente tiene que ser **GitHub Actions**, y en *Settings → Secrets and variables → Actions →
Variables* se crea `KORE_PAGES` con `true`.
El plan reserva esa activación para el cierre de la fase 4.
