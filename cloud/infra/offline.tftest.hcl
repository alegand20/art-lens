mock_provider "google" {}
run "no_approval" {
  command         = plan
  expect_failures = [var.billing_verified]
}
run "base_without_vertex" {
  command = plan
  variables {
    billing_verified = true
  }
  assert {
    condition = (
      !contains(keys(google_project_service.api), "aiplatform.googleapis.com") &&
      !contains(keys(google_project_iam_member.runtime), "roles/aiplatform.user") &&
      contains(keys(google_project_iam_member.runtime), "roles/datastore.user") &&
      length(google_cloud_run_v2_service.api) == 0 &&
      length(google_cloud_run_v2_job.populate) == 0 && length(google_cloud_run_v2_job_iam_member.start_population) == 0
    )
    error_message = "The initial plan must keep Firestore access without Vertex AI or Cloud Run workloads."
  }
}

run "demo_configuration" {
  command = plan
  variables {
    billing_verified = true
    image            = "europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    node_hashes      = { rome = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }
  }
  assert {
    condition     = google_cloud_run_v2_service.api[0].template[0].scaling[0].min_instance_count == 0 && google_cloud_run_v2_service.api[0].template[0].scaling[0].max_instance_count == 2
    error_message = "Check autoscaling limits."
  }
  assert {
    condition     = google_cloud_run_v2_service.api[0].template[0].timeout == "135s"
    error_message = "The Cloud Run API request timeout must be 135 seconds."
  }
  assert {
    condition = (
      !contains(keys(google_project_service.api), "aiplatform.googleapis.com") &&
      !contains(keys(google_project_iam_member.runtime), "roles/aiplatform.user")
    )
    error_message = "Deploying the backend alone must not enable Vertex AI or grant access to it."
  }
  assert {
    condition     = var.gemini_call_limit == 0 && google_storage_bucket.refs.public_access_prevention == "enforced"
    error_message = "Private assets and disabled inference are required at bootstrap."
  }
}

run "gemini_enabled" {
  command = plan
  variables {
    billing_verified  = true
    image             = "europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    node_hashes       = { rome = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }
    gemini_call_limit = 2
  }
  assert {
    condition = (
      google_project_service.api["aiplatform.googleapis.com"].service == "aiplatform.googleapis.com" &&
      google_project_iam_member.runtime["roles/aiplatform.user"].role == "roles/aiplatform.user" &&
      contains(keys(google_project_iam_member.runtime), "roles/datastore.user")
    )
    error_message = "A positive limit must enable Vertex AI and grant its role alongside Firestore access."
  }
}

run "separate_population_job" {
  command = plan
  variables {
    billing_verified = true
    image            = "europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    node_hashes      = { demo = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }
  }
  assert {
    condition     = var.min_artworks == 20 && google_cloud_run_v2_job.populate[0].template[0].task_count == 1 && google_cloud_run_v2_job.populate[0].template[0].template[0].max_retries == 0
    error_message = "One separate task without automatic Cloud Run retries."
  }

  assert {
    condition     = length(google_cloud_run_v2_job_iam_member.start_population) == 1 && google_cloud_run_v2_job_iam_member.start_population[0].role == "roles/run.invoker" && google_cloud_run_v2_job_iam_member.start_population[0].name == "art-lens-populate"
    error_message = "Grant job invocation only on the population job."
  }
}

run "manual_population" {
  command = plan
  variables {
    billing_verified = true
    image            = "europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    node_hashes      = { demo = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }
    auto_populate    = false
  }
  assert {
    condition     = length(google_cloud_run_v2_job_iam_member.start_population) == 0 && length(google_cloud_run_v2_job.populate) == 1 && [for env in google_cloud_run_v2_service.api[0].template[0].containers[0].env : env.value if env.name == "POPULATION_JOB"] == [""]
    error_message = "Manual mode must not expose dispatch to the API."
  }
}

run "measurements" {
  command = plan
  variables {
    billing_verified  = true
    image             = "europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    node_hashes       = { rome = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }
    gemini_call_limit = 1000
    freeze_catalog    = true
    auto_populate     = false
  }
  assert {
    condition = (
      alltrue([for k, v in { FREEZE_CATALOG = "true", GEMINI_CALL_LIMIT = "1000", POPULATION_JOB = "" } :
        [for env in google_cloud_run_v2_service.api[0].template[0].containers[0].env : env.value if env.name == k] == [v]
      ]) &&
      [for env in google_cloud_run_v2_job.populate[0].template[0].template[0].containers[0].env : env.value if env.name == "FREEZE_CATALOG"] == ["true"] &&
      length(google_cloud_run_v2_job_iam_member.start_population) == 0
    )
    error_message = "Measurements require a frozen catalogue and 1000 cumulative attempts."
  }
}

run "over_limit" {
  command = plan
  variables {
    billing_verified  = true
    gemini_call_limit = 1001
  }
  expect_failures = [var.gemini_call_limit]
}
