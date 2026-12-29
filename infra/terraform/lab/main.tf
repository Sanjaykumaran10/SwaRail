terraform {
  required_version = ">= 1.6, < 2.0"
  required_providers {
    kubernetes = {
      source  = "hashicorp/kubernetes"
      version = "2.38.0"
    }
  }
}

variable "kubeconfig_path" {
  type        = string
  default     = "~/.kube/config"
  description = "Path to the kubeconfig containing the disposable kind-swarail context."
}

# Fixed disposable kind context, not a cloud provider or a paid cluster.
provider "kubernetes" {
  config_path    = pathexpand(var.kubeconfig_path)
  config_context = "kind-swarail"
}

resource "kubernetes_namespace_v1" "lab" {
  metadata {
    name = "swarail-lab"
    labels = {
      project = "swarail"
      purpose = "distributed-systems-lab"
    }
  }
}

resource "kubernetes_resource_quota_v1" "lab" {
  metadata {
    name      = "lab-object-quota"
    namespace = kubernetes_namespace_v1.lab.metadata[0].name
  }

  spec {
    hard = {
      pods                   = "20"
      persistentvolumeclaims = "6"
      services               = "12"
    }
  }
}

output "namespace" {
  value = kubernetes_namespace_v1.lab.metadata[0].name
}
