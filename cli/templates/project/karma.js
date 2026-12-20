// kotlinx-io, a Ktor dependency, reads `import.meta` in its Node code. Browsers skip that code, but Karma
// loads the test bundle as a classic script, so even parsing `import.meta` fails. Replace it with an empty object.
;(function (config) {
    const webpack = require("webpack");
    config.webpack.plugins.push(new webpack.DefinePlugin({ "import.meta": "({})" }));
})(config);
