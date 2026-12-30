package com.github.unhappychoice.circleci

internal fun jobDetailsJson(projectSlug: String) = """
    {
      "web_url": "https://app.circleci.com/jobs/123",
      "project": {
        "id": "497f6eca-6276-4993-bfeb-53cbbbba6f08",
        "slug": "$projectSlug",
        "name": "api-preview-docs",
        "external_url": "https://github.com/CircleCI-Public/api-preview-docs"
      },
      "parallel_runs": [{"index": 0, "status": "success"}],
      "started_at": "2020-01-13T18:51:40Z",
      "latest_workflow": {"id": "8469d90e-f7b9-4642-80da-8aa6244431ac", "name": "build-and-test"},
      "name": "build",
      "executor": {"type": "docker", "resource_class": "medium"},
      "parallelism": 1,
      "status": "success",
      "number": 123,
      "pipeline": {"id": "5034460f-c7c4-4c43-9457-de07e2029e7b"},
      "duration": 42000,
      "created_at": "2020-01-13T18:51:38Z",
      "messages": [{"type": "info", "message": "Job completed", "reason": "success"}],
      "contexts": [{"name": "build-context"}],
      "organization": {"name": "CircleCI-Public"},
      "queued_at": "2020-01-13T18:51:39Z",
      "stopped_at": "2020-01-13T18:52:22Z"
    }
""".trimIndent()
