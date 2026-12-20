# Interactive Kore guide

This English and Spanish site teaches Kore through a Compose Desktop task app. It uses Astro, Starlight,
MDX and Expressive Code. See the [repository README](../README.md) for installation and compatibility.

## Run the site

Use Node 24, the same version as CI.

```sh
cd site
npm install
npm run dev
```

Open <http://localhost:4321/kore/>. The [sample](http://localhost:4321/kore/sample/) shows a counter's
screen contract and ViewModel.

| Command | Purpose |
|---|---|
| `npm run dev` | Serve the site locally with live reload. |
| `npm run build` | Write `dist/` and validate internal links and anchors. |
| `npm run record [step]` | Run JVM tests, update recordings and check KSP intent dispatch. |
| `npm run verify [step]` | Repeat the recording process in a temporary directory and compare the results with the tracked files. |
| `npm run diagnostics` | Regenerate the catalog from [processor.md](../doc/processor.md) and [processor.es.md](../doc/processor.es.md). |
| `npm run diagnostics -- --check` | Fail if the tracked catalog differs from the documentation. |
| `npm test` | Build the site and test catalog search and Markdown output for agents. |
| `npm run preview` | Serve the production build locally under `/kore/`. |

Track `package-lock.json` when you generate it or update dependencies. With the lockfile in place,
run `npm ci` to reproduce the CI installation.

## Markdown for agents

`npm run build` generates Markdown for both languages. Paths below are relative to `/kore/`.

| Language | Index | Full content | Individual page |
|---|---|---|---|
| English (`/kore/`) | `llms.txt` | `llms-full.txt` | `<slug>/index.md` |
| Spanish (`/kore/es/`) | `es/llms.txt` | `es/llms-full.txt` | `es/<slug>/index.md` |

Each documentation page advertises its Markdown file with `rel="alternate"` and `type="text/markdown"`.

## Project layout

- `astro.config.mjs` configures Starlight, the menu, the language and the `/kore/` base path.
- `ec.config.mjs` configures code blocks, line numbers and collapsible sections.
- `src/content/docs/` includes the home page, tutorial index and sample. Starlight serves the 404 page
  with text from `src/content/i18n/`.
- `src/data/diagnostics.json` contains the generated catalog. After editing the tables in `doc/processor.md`
  and `doc/processor.es.md`, run `npm run diagnostics` and track the JSON alongside both documents.
- `src/styles/theme.css` and `src/assets/` contain the theme and logo variants.
- `src/data/tutorial-steps.mjs` sets the order of the 13 steps.
- `tutorial/<step>/` contains each Gradle project.
- [src/components/README.md](src/components/README.md) describes the tutorial components.

## Legacy links

After indexing the site, the build writes HTML redirects for the 45 old Spanish paths in
`scripts/legacy-routes.json`. Each path keeps a full copy of the corresponding Spanish `index.md`.
For example, `/kore/guias/red/index.md` has the same content as `/kore/es/guides/networking/index.md`.

The six paths in `src/lib/legacy-fragments.ts` still serve English pages. Spanish headings on
these paths redirect to the corresponding Spanish page. An unfragmented URL opens English.
On these six shared paths, `index.md` under `/kore/` is now in English. Use the same path under
`/kore/es/` for Spanish.

## Add a page

1. Create matching files under `src/content/docs/` and `src/content/docs/es/`. Use the same English slug
   and localize the title, description, body and links.
2. Add the page to the menu in `astro.config.mjs` when ready. For a tutorial step, use the slug from
   `src/data/tutorial-steps.mjs` and put the MDX file in `src/content/docs/tutorial/`.
3. Include the base path and trailing slash in internal links, as in `/kore/tutorial/` and `/kore/es/tutorial/`.
4. Run `npm run build` to check routes and anchors.

## Add or change a step

1. Use the index slug for the project and the MDX file. Copy the settings from an existing step to include
   the checkout, plugin and catalog. Keep `:app` as the entry point. In a multi-module project, use the
   current project prefix to resolve dependencies between modules.
2. Write tests in the module that contains each ViewModel. Use `runKoreTest`, the internal KSP dispatcher
   and one effect collector per ViewModel. Map values explicitly to JSON and preserve scenario and event IDs
   across revisions. In virtual time tests, capture intermediate states before advancing the clock.
   The shared recorder lives in `tutorial/recorder/`. Use one test per step to collect all scenarios and
   write the recording.
3. Declare the module that writes the JSON and the observed KSP dispatches in `src/data/tutorial-recordings.mjs`.
   The script checks the generated branches against the action for each recorded intent.
4. From the repository root, run the command in the step's README. From `site/`, run `npm run record -- <step>`
   and review the changes in `src/data/recordings/`. Track the JSON. Run `npm run verify -- <step>` and
   `npm run build` to check the result.
5. In the MDX file, reference project files with `TutorialCode` or `TutorialDiff` and explain how to test the
   step with `Checkpoint`. If `MviTimeline` selects events, use their IDs from the JSON. Add an entry in
   `src/data/tutorial-steps.mjs` to include the page in the menu.

`./gradlew tutorialTest -Pkore.tutorial=true -Pkore.ios=false` includes the tutorial projects and runs their
JVM tests in one build. Add `-Pkore.tutorial.step=<step>` to run one step. The scripts record in this mode
because KSP output includes the module's Gradle path. Runs with `-p` compile and test the same code with
short paths such as `:app`.

## Check the build

Run `npm run diagnostics -- --check`, `npm test`, `npm run build` and `npm run preview`. Open
<http://localhost:4321/kore/> to test Starlight search. The build generates the search index.
On mobile, check the sidebar and wide tables. Test focus and contrast in both themes and enable
the reduced motion preference. A direct link to a diagnostic should open its message. A missing URL
should show the Starlight 404 page.

## Deployment

The [site workflow](../.github/workflows/pages.yml) verifies the tutorial and catalog and builds the site
on each pull request, push to `main` and manual run. On `main`, it publishes `site/dist` under `kore/`
on the `main` branch of `keltam-labs/docs`. The workflow uses the `DOCS_DEPLOY_KEY` secret.
The public repository serves the site at <https://docs.keltam.com/kore/>.
