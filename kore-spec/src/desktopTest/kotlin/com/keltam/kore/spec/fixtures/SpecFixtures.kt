package com.keltam.kore.spec.fixtures

internal val emptyInputSchema = $$"""
    {"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object",
     "properties":{},"required":[],"additionalProperties":false}
""".trimIndent()

internal val driverSpec = """
    {
      "schemaVersion":4,
      "modules":[{
        "id":"app","useCases":[],"repositories":[],"dataSources":[],"apis":[],"substates":[],
        "graphs":[{"name":"OtherGraph","host":"com.keltam.kore.driver.second.Panel"}],
        "screens":[
          {"route":{"name":"Main","type":"main"},"viewModel":"Model","description":"",
           "kind":"Screen","graph":"Main","inputSchema":$emptyInputSchema},
          {"route":{"name":"Panel","type":"panel"},"description":"Side panel","viewModel":"Model",
           "kind":"Screen","graph":"Main","inputSchema":$emptyInputSchema},
          {"route":{"name":"Protected","type":"protected"},"description":"Protected panel","viewModel":"Model",
           "kind":"Screen","graph":"Main","inputSchema":$emptyInputSchema},
          {"route":{"name":"Target","type":"target"},"description":"Final destination","viewModel":"Model",
           "kind":"Screen","graph":"Main","inputSchema":$emptyInputSchema},
          {"route":{"name":"Hidden","type":"hidden"},"description":"Private","viewModel":"Model","driver":false,
           "kind":"Screen","graph":"Main","inputSchema":$emptyInputSchema},
          {"route":{"name":"Other","type":"other"},"description":"","viewModel":"Model","graph":"OtherGraph",
           "kind":"Screen","inputSchema":$emptyInputSchema}
        ],
        "viewModels":[{
          "name":"Model","dispatchable":true,"uiState":{"name":"State","fields":[]},
          "description":"","effects":[],"substates":[],
          "intents":[
            {"name":"Open","type":"open","description":"Open the protected panel",
             "inputSchema":$emptyInputSchema,"fields":[],
             "action":{"name":"open","handles":"Open","returnsResult":[],
               "navigatesTo":[{"name":"Protected","type":"protected"},{"name":"Target","type":"target"}]}},
            {"name":"Secret","type":"secret","description":"","inputSchema":$emptyInputSchema,"fields":[],
             "action":{"name":"secret","handles":"Secret","driver":false,"navigatesTo":[],"returnsResult":[]}}
          ]
        }]
      }]
    }
""".trimIndent()

internal fun singleScreenSpec(route: String): String = """
    {"schemaVersion":4,"modules":[{
      "id":"app","viewModels":[],"useCases":[],"repositories":[],"dataSources":[],"apis":[],"substates":[],
      "screens":[{
        "route":{"name":"$route","type":"$route"},"graph":"Main","kind":"Screen",
        "description":"","viewModel":"","inputSchema":$emptyInputSchema
      }]
    }]}
    """.trimIndent()
