locals {
  project          = "project-mobile-1"
  region           = "europe-west1"
  gemini_enabled   = var.gemini_call_limit > 0
  dispatch_enabled = var.image != "" && var.auto_populate && !var.freeze_catalog
  services = setunion(
    toset([
      "run.googleapis.com",
      "artifactregistry.googleapis.com",
      "storage.googleapis.com",
      "firestore.googleapis.com",
      "iam.googleapis.com",
      "logging.googleapis.com",
      "monitoring.googleapis.com",
    ]),
    local.gemini_enabled ? toset(["aiplatform.googleapis.com"]) : toset([]),
  )
  runtime_roles = setunion(
    toset(["roles/datastore.user"]),
    local.gemini_enabled ? toset(["roles/aiplatform.user"]) : toset([]),
  )
}
provider "google" {
  project = local.project
  region  = local.region
}
variable "billing_verified" {
  type    = bool
  default = false
  validation {
    condition     = var.billing_verified
    error_message = "Deployment locked. Recheck educational credits, billing and authorization first."
  }
}
variable "image" {
  type    = string
  default = ""
  validation {
    condition     = var.image == "" || startswith(var.image, "europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend@sha256:")
    error_message = "Use an immutable backend digest."
  }
}
variable "node_hashes" {
  type    = map(string)
  default = {}
  validation {
    condition     = alltrue([for k, v in var.node_hashes : can(regex("^[a-z0-9-]+$", k)) && can(regex("^[a-f0-9]{64}$", v))])
    error_message = "Supply only SHA-256 digests of independent random node secrets."
  }
}
variable "freeze_catalog" {
  description = "Disable publication by recognition and the population job during measurements."
  type        = bool
  default     = false
}
variable "gemini_call_limit" {
  description = "Cumulative Gemini call limit. A positive value also enables the Vertex AI API and grants the runtime role."
  type        = number
  default     = 0
  validation {
    condition     = var.gemini_call_limit >= 0 && var.gemini_call_limit <= 1000 && floor(var.gemini_call_limit) == var.gemini_call_limit
    error_message = "Set a total cap between 0 and 1000 calls."
  }
}
resource "google_project_service" "api" {
  for_each           = local.services
  service            = each.value
  disable_on_destroy = false
}
resource "google_artifact_registry_repository" "images" {
  depends_on    = [google_project_service.api]
  location      = local.region
  repository_id = "art-lens"
  format        = "DOCKER"
}
resource "google_service_account" "runtime" {
  depends_on   = [google_project_service.api]
  account_id   = "art-lens-run"
  display_name = "Art Lens Cloud Run"
}
resource "google_project_iam_member" "runtime" {
  depends_on = [google_project_service.api]
  project    = local.project
  for_each   = local.runtime_roles
  role       = each.key
  member     = "serviceAccount:${google_service_account.runtime.email}"
}
resource "google_firestore_database" "catalog" {
  depends_on              = [google_project_service.api]
  project                 = local.project
  name                    = "(default)"
  location_id             = local.region
  type                    = "FIRESTORE_NATIVE"
  delete_protection_state = "DELETE_PROTECTION_ENABLED"
  lifecycle {
    prevent_destroy = true
  }
}
resource "google_storage_bucket" "refs" {
  depends_on                  = [google_project_service.api]
  name                        = "${local.project}-art-lens-refs"
  location                    = local.region
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  force_destroy               = false
}
resource "google_storage_bucket_iam_member" "refs" {
  for_each = toset(["roles/storage.objectCreator", "roles/storage.objectViewer"])
  bucket   = google_storage_bucket.refs.name
  role     = each.key
  member   = "serviceAccount:${google_service_account.runtime.email}"
}
resource "google_cloud_run_v2_service" "api" {
  count               = var.image == "" ? 0 : 1
  depends_on          = [google_project_iam_member.runtime, google_storage_bucket_iam_member.refs, google_firestore_database.catalog, google_cloud_run_v2_job_iam_member.start_population]
  name                = "art-lens"
  location            = local.region
  deletion_protection = false
  lifecycle {
    precondition {
      condition     = length(var.node_hashes) > 0
      error_message = "Register a node digest before deploying."
    }
  }
  template {
    service_account                  = google_service_account.runtime.email
    timeout                          = "135s"
    max_instance_request_concurrency = 4
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    containers {
      image = var.image
      resources {
        limits   = { cpu = "1", memory = "1Gi" }
        cpu_idle = true
      }
      env {
        name  = "ASSET_BUCKET"
        value = google_storage_bucket.refs.name
      }
      env {
        name  = "NODE_HASHES"
        value = jsonencode(var.node_hashes)
      }
      env {
        name  = "MIN_ARTWORKS"
        value = tostring(var.min_artworks)
      }
      env {
        name  = "POPULATION_JOB"
        value = local.dispatch_enabled ? google_cloud_run_v2_job.populate[0].id : ""
      }
      env {
        name  = "FREEZE_CATALOG"
        value = tostring(var.freeze_catalog)
      }
      env {
        name  = "GEMINI_CALL_LIMIT"
        value = tostring(var.gemini_call_limit)
      }
    }
  }
}
# Firebase and node bearer tokens are validated by the application.
resource "google_cloud_run_v2_service_iam_member" "clients" {
  count    = var.image == "" ? 0 : 1
  location = local.region
  name     = google_cloud_run_v2_service.api[0].name
  role     = "roles/run.invoker"
  member   = "allUsers"
}
output "base_url" {
  value = try(google_cloud_run_v2_service.api[0].uri, null)
}
output "bucket" { value = google_storage_bucket.refs.name }

variable "min_artworks" {
  description = "Target per enabled node, checked by the separate catalog job"
  type        = number
  default     = 20
  validation {
    condition     = var.min_artworks >= 0 && floor(var.min_artworks) == var.min_artworks
    error_message = "Use a non-negative integer."
  }
}

variable "auto_populate" {
  description = "Let authenticated node registration and sync trigger the catalog job when needed."
  type        = bool
  default     = true
}

# One separate worker. Only the API runtime can request a run through this binding.
resource "google_cloud_run_v2_job_iam_member" "start_population" {
  count    = local.dispatch_enabled ? 1 : 0
  location = local.region
  name     = google_cloud_run_v2_job.populate[0].name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${google_service_account.runtime.email}"
}

resource "google_cloud_run_v2_job" "populate" {
  count               = var.image == "" ? 0 : 1
  depends_on          = [google_project_iam_member.runtime, google_storage_bucket_iam_member.refs, google_firestore_database.catalog]
  name                = "art-lens-populate"
  location            = local.region
  deletion_protection = false
  template {
    task_count  = 1
    parallelism = 1
    template {
      service_account = google_service_account.runtime.email
      timeout         = "1800s"
      max_retries     = 0
      containers {
        image   = var.image
        command = ["python", "-m", "lens.populate", "--cloud"]
        env {
          name  = "ASSET_BUCKET"
          value = google_storage_bucket.refs.name
        }
        env {
          name  = "FREEZE_CATALOG"
          value = tostring(var.freeze_catalog)
        }
        env {
          name  = "MIN_ARTWORKS"
          value = tostring(var.min_artworks)
        }
      }
    }
  }
}
