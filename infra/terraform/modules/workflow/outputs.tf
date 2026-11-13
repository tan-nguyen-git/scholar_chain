output "state_machine_arn" {
  description = "Bounded-pipeline state machine ARN."
  value       = aws_sfn_state_machine.pipeline.arn
}

output "state_machine_name" {
  description = "Bounded-pipeline state machine name."
  value       = aws_sfn_state_machine.pipeline.name
}

output "run_events_queue_url" {
  description = "Run-events queue URL."
  value       = aws_sqs_queue.run_events.id
}

output "run_events_queue_name" {
  description = "Run-events queue name."
  value       = aws_sqs_queue.run_events.name
}

output "run_events_dlq_name" {
  description = "Run-events dead-letter queue name."
  value       = aws_sqs_queue.run_events_dlq.name
}

output "log_group_name" {
  description = "State machine log group."
  value       = aws_cloudwatch_log_group.states.name
}
