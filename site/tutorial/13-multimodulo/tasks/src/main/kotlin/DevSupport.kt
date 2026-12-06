package tutorial.tasks

import tutorial.network.withDevServer

fun withTasksDevServer(run: () -> Unit) = withDevServer(run)
