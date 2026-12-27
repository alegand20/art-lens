mock_provider "google" {}
run "no_approval" {
  command         = plan
  expect_failures = [var.billing_verified]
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
    condition     = var.gemini_call_limit == 0 && google_storage_bucket.refs.public_access_prevention == "enforced"
    error_message = "Private assets and disabled inference are required at bootstrap."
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
    error_message = "One explicit task without automatic retries."
  }
}
