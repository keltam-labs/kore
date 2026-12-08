if (config.devServer) {
    config.devServer.historyApiFallback = {
        disableDotRule: true,
        htmlAcceptHeaders: ["text/html", "application/xhtml+xml"],
    };
}
