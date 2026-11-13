# Foundation: account-wide cost guard and cost-allocation tags.
#
# The budget is account-wide on purpose: the course account is the human's own
# account (carried-constraints.md section 1), so every AWS charge counts toward
# the USD 25 ceiling, whether or not it carries ScholarChain tags.
#
# IMPORTANT: AWS Budgets is a notifier, not a limiter. Crossing 10, 15, 20 or 25
# sends email and nothing else; resources keep running and keep charging.
# Billing data also lags by several hours. The only real cap is deleting or
# stopping resources. Anthropic and Voyage charges are not visible here.

resource "aws_budgets_budget" "project_ceiling" {
  name         = "${var.name_prefix}-project-ceiling"
  budget_type  = "COST"
  limit_amount = format("%.2f", var.budget_limit_usd)
  limit_unit   = "USD"
  time_unit    = var.budget_time_unit

  time_period_start = var.budget_time_period_start

  # Count every charge type: refunds and credits are excluded so the alert
  # reflects gross spend, which is what the ceiling is about.
  cost_types {
    include_credit             = false
    include_refund             = false
    include_discount           = true
    include_tax                = true
    include_subscription       = true
    include_support            = true
    include_upfront            = true
    include_recurring          = true
    include_other_subscription = true
    use_blended                = false
    use_amortized              = false
  }

  dynamic "notification" {
    for_each = toset(var.budget_alert_thresholds_usd)
    content {
      comparison_operator        = "GREATER_THAN"
      threshold                  = notification.value
      threshold_type             = "ABSOLUTE_VALUE"
      notification_type          = "ACTUAL"
      subscriber_email_addresses = var.budget_alert_emails
    }
  }

  # A forecast warning at the ceiling itself: fires when AWS predicts the
  # period will end above the limit, which is earlier than any ACTUAL alert.
  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 100
    threshold_type             = "PERCENTAGE"
    notification_type          = "FORECASTED"
    subscriber_email_addresses = var.budget_alert_emails
  }

  tags = var.required_tags

  # Lifecycle decision: not stateful data. Destroying it loses no data; it is
  # recreated on the next apply. No prevent_destroy, so cleanup can remove it.
}

resource "aws_ce_cost_allocation_tag" "this" {
  for_each = var.activate_cost_allocation_tags ? toset(var.cost_allocation_tag_keys) : toset([])

  tag_key = each.value
  status  = "Active"
}
