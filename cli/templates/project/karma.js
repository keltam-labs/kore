// kotlinx-io, que llega con Ktor, lee `import.meta` en su código de Node. En el navegador ese código no corre, pero
// karma carga el bundle de los tests como script clásico, donde `import.meta` no se puede ni escribir: el bundle
// entero falla al cargarse. Aquí se reemplaza por un objeto vacío.
;(function (config) {
    const webpack = require("webpack");
    config.webpack.plugins.push(new webpack.DefinePlugin({ "import.meta": "({})" }));
})(config);
