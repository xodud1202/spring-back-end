package com.xodud1202.springbackend.controller;

import java.sql.SQLException;
import javax.sql.DataSource;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthCheckController {
	private final DataSource dataSource;

	public HealthCheckController(DataSource dataSource) {
		this.dataSource = dataSource;
	}

	@GetMapping("/healthcheck")
	public ResponseEntity<String> healthCheck() {
		try (var connection = dataSource.getConnection();
			 var statement = connection.createStatement()) {
			statement.setQueryTimeout(2);
			try (var result = statement.executeQuery("SELECT 1")) {
				if (result.next() && result.getInt(1) == 1) {
					return response(HttpStatus.OK, "OK");
				}
			}
		} catch (SQLException ignored) {
			// Never expose database connection details from the public health endpoint.
		}
		return response(HttpStatus.SERVICE_UNAVAILABLE, "DB_UNAVAILABLE");
	}

	private static ResponseEntity<String> response(HttpStatus status, String body) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
	}
}
