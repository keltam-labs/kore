// Ktor pulls in kotlinx-io, whose Node code reads `import.meta`. Browsers never run that code, but Karma
// loads the test bundle as a classic script, where even parsing `import.meta` fails.
// Replace it with an empty object so the bundle loads.
;(function (config) {
    const webpack = require("webpack");
    config.webpack.plugins.push(new webpack.DefinePlugin({ "import.meta": "({})" }));
})(config);
