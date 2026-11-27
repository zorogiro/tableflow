# 0005. Eureka for local development, platform discovery on ECS

- Status: proposed
- Date: 2026-11-27

## Context
The gateway, and later the one synchronous call to kitchen-service, need to find
service instances. Locally the services run as plain processes. In production they
run on ECS Fargate, which has its own discovery and health management.

## Decision
- **Local and development:** a Eureka server (`discovery-server`). The gateway and
  services register with it and the gateway resolves them with `lb://` addresses.
- **ECS:** no Eureka. Set `eureka.client.enabled=false` and give the gateway and
  clients plain DNS names provided by ECS Service Connect. Every target address
  must therefore be configurable, with the `lb://` address only as the default.
- Services fetch configuration first (they know the config server address) and do
  not use the registry to find the config server.
- Eureka health propagation stays off. With it on, an instance registers as `DOWN`
  while starting and its own health endpoint answers 503 for about 30 seconds,
  until the registry reports `UP` again. Health is judged by whoever runs the
  process: readiness probes locally, ECS and the load balancer in production.

## Alternatives considered
- Eureka on ECS too: the same behaviour everywhere, but one more service to run,
  pay for and keep available, duplicating what the platform already does.
- Fixed URLs everywhere: simplest, but local development loses the multi-instance
  load balancing this project wants to demonstrate.
- Kubernetes or Consul: more capable and more to operate; EKS is outside the
  budget.

## Consequences
- Local and production discovery differ, so routing configuration needs a test for
  both forms of address.
- An instance that is running but unhealthy (for example without its database)
  stays registered locally and keeps receiving requests.
- The local registry is tuned for quick updates (short lease, no
  self-preservation). Those settings must not be copied to a shared registry.
- The config server and the registry have no authentication. They are for trusted
  local use only; whether the config server runs on ECS at all is to be settled
  with the Terraform work (T27).
