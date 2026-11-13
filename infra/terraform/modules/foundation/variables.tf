variable "name_prefix" {
  description = "Prefix for every resource name in this environment, for example scholarchain-course. No 12-digit token, no 'amazonaws' (Phase 11 human decision 16)."
  type        = string

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{2,30}$", var.name_prefix)) && !can(regex("[0-9]{12}", var.name_prefix)) && !can(regex("amazonaws", var.name_prefix))
    error_message = "name_prefix must be 3-31 lowercase letters, digits or hyphens, start with a letter, and contain no 12-digit token and no 'amazonaws'."
  }
}

variable "required_tags" {
  description = "Tags every resource must carry. The same map is set as provider default_tags in the environment root. This module only validates it and attaches it to the budget."
  type        = map(string)

  validation {
    condition = alltrue([
      for k in ["Project", "Environment", "Owner", "ManagedBy", "CostCenter", "Lifecycle"] :
      contains(keys(var.required_tags), k) && length(trimspace(lookup(var.required_tags, k, ""))) > 0
    ])
    error_message = "required_tags must contain non-empty Project, Environment, Owner, ManagedBy, CostCenter and Lifecycle."
  }
}

variable "budget_limit_usd" {
  description = "Budget limit in USD for the budget period. NOT an AWS-enforced cap: AWS Budgets only notifies, it never stops spend."
  type        = number
  # Default 25: the instructor's recommended USD 25 cumulative ceiling for the
  # whole project (carried-constraints.md section 1). It covers AWS only; the
  # Anthropic and Voyage charges count toward the same 25 but are invisible to
  # AWS Budgets and must be tracked by hand.
  default = 25

  validation {
    condition     = var.budget_limit_usd > 0 && var.budget_limit_usd <= 25
    error_message = "budget_limit_usd must be greater than 0 and at most 25 (the project ceiling)."
  }
}

variable "budget_alert_thresholds_usd" {
  description = "Absolute USD amounts of ACTUAL spend at which AWS Budgets emails the subscribers."
  type        = list(number)
  # Default 10, 15, 20: the instructor's required alert points
  # (carried-constraints.md section 1), all below the 25 ceiling so the last
  # alert still leaves USD 5 of headroom for cleanup.
  default = [10, 15, 20]

  validation {
    condition     = length(var.budget_alert_thresholds_usd) >= 1 && alltrue([for t in var.budget_alert_thresholds_usd : t > 0 && t < 25])
    error_message = "Each alert threshold must be greater than 0 and below the USD 25 ceiling."
  }
}

variable "budget_alert_emails" {
  description = "Email addresses that receive budget alerts. Supplied by the human at plan time (for example TF_VAR_budget_alert_emails); never committed. No default: a budget with no subscriber would alert nobody."
  type        = list(string)
  sensitive   = true # round 4, A3-4: addresses are personal data; the plan masks them

  validation {
    condition     = length(var.budget_alert_emails) >= 1 && alltrue([for e in var.budget_alert_emails : can(regex("^[^@[:space:]]+@[^@[:space:]]+\\.[^@[:space:]]+$", e))])
    error_message = "budget_alert_emails needs at least one well-formed email address."
  }
}

variable "budget_time_unit" {
  description = "AWS Budgets period. ANNUALLY makes the limit behave as a cumulative ceiling for a project that ends inside one year."
  type        = string
  # Default ANNUALLY: the USD 25 is cumulative across all phases, not monthly.
  # A MONTHLY budget would reset on the first of the month and hide the
  # cumulative total for a project running through late November.
  default = "ANNUALLY"

  validation {
    condition     = contains(["MONTHLY", "QUARTERLY", "ANNUALLY"], var.budget_time_unit)
    error_message = "budget_time_unit must be MONTHLY, QUARTERLY or ANNUALLY."
  }
}

variable "budget_time_period_start" {
  description = "Start of the budget period, format YYYY-MM-DD_hh:mm (UTC)."
  type        = string
  # Default 2026-11-01_00:00: the first day of the month in which Phase 12
  # starts (2026-11-12), so any charge from the first cloud phase onward is
  # inside the period. No AWS resource existed before this date
  # (prompt.md section 1: "No cloud call has ever been made by any phase").
  default = "2026-11-01_00:00"

  validation {
    condition     = can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}:[0-9]{2}$", var.budget_time_period_start))
    error_message = "budget_time_period_start must have the form YYYY-MM-DD_hh:mm."
  }
}

variable "activate_cost_allocation_tags" {
  description = "Activate the Project, Environment and CostCenter tag keys as cost-allocation tags in Billing."
  type        = bool
  # Default false (0 activations): activation works only in a management or
  # standalone payer account, and AWS refuses to activate a tag key that
  # Billing has not yet seen on a resource. Turn on after the first apply has
  # created tagged resources ("where course accounts allow", spec line 1769).
  default = false
}

variable "cost_allocation_tag_keys" {
  description = "Tag keys to activate as cost-allocation tags when activate_cost_allocation_tags is true."
  type        = list(string)
  # Default 3 keys: the minimum needed to split cost by project, environment
  # and cost center in Cost Explorer.
  default = ["Project", "Environment", "CostCenter"]
}
