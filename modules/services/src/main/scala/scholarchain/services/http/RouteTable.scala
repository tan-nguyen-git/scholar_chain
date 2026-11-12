package scholarchain.services.http

import scholarchain.services.ServiceSettings

/**
 * One row of the route table: method, path template, the scope a caller needs (None: no
 * authentication) and the timeout the route applies.
 */
final case class RouteSpec(
    method: String,
    template: String,
    scope: Option[Scope],
    timeoutMillis: Long
)

object RouteTable {

  /**
   * Every route, in the order the router tries them. `POST /v1/query` waits up to the synchronous
   * budget from configuration, plus one store step before and after; the others use the timeout
   * table of [[ServiceSettings.timeouts]].
   */
  def of(settings: ServiceSettings, synchronousDeadlineMs: Long): Vector[RouteSpec] = {
    val t = settings.timeouts
    Vector(
      RouteSpec("GET", "/healthz", None, 0L),
      RouteSpec("GET", "/readyz", None, t.readinessMillis),
      // In-memory counters only: no downstream call, so no route timeout (0).
      RouteSpec("GET", "/metrics", Some(Scope.Read), 0L),
      RouteSpec("POST", "/v1/query", Some(Scope.Query), synchronousDeadlineMs + t.storeCallMillis),
      RouteSpec("GET", "/v1/jobs/{jobId}", Some(Scope.Read), t.jobReadMillis),
      RouteSpec("GET", "/v1/jobs/{jobId}/result", Some(Scope.Read), t.jobReadMillis),
      RouteSpec("GET", "/v1/evidence/{evidenceId}", Some(Scope.Read), t.evidenceMillis),
      RouteSpec("GET", "/v1/graph/nodes/{nodeId}", Some(Scope.Read), t.graphNodeMillis),
      RouteSpec(
        "GET",
        "/v1/graph/nodes/{nodeId}/neighbors",
        Some(Scope.Read),
        t.graphNeighborsMillis
      ),
      RouteSpec("GET", "/v1/explain/{queryId}", Some(Scope.Read), t.explainMillis)
    )
  }

  /** The metrics label of a request: its route template, never the raw path. */
  def templateOf(rawPath: String): String = {
    val s = rawPath.split('/').toVector.filter(_.nonEmpty)
    s match {
      case Vector("healthz") => "/healthz"
      case Vector("readyz") => "/readyz"
      case Vector("metrics") => "/metrics"
      case Vector("v1", "query") => "/v1/query"
      case Vector("v1", "jobs", _) => "/v1/jobs/{jobId}"
      case Vector("v1", "jobs", _, "result") => "/v1/jobs/{jobId}/result"
      case Vector("v1", "evidence", _) => "/v1/evidence/{evidenceId}"
      case Vector("v1", "graph", "nodes", _) => "/v1/graph/nodes/{nodeId}"
      case Vector("v1", "graph", "nodes", _, "neighbors") => "/v1/graph/nodes/{nodeId}/neighbors"
      case Vector("v1", "explain", _) => "/v1/explain/{queryId}"
      case _ => "unmatched"
    }
  }
}
