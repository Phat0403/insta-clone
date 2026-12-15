# Used by .github/workflows/infra.yml (tflint --recursive). Bundled Terraform rules only, so CI
# needs no plugin downloads.
plugin "terraform" {
  enabled = true
  preset  = "recommended"
}
