output "budget_name" {
  description = "Name of the account-wide project budget."
  value       = aws_budgets_budget.project_ceiling.name
}

output "budget_limit_usd" {
  description = "Budget limit in USD (notification only, not enforced)."
  value       = var.budget_limit_usd
}

output "budget_alert_thresholds_usd" {
  description = "ACTUAL-spend alert thresholds in USD."
  value       = var.budget_alert_thresholds_usd
}
