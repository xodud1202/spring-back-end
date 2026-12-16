package com.xodud1202.springbackend.controller;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthCheckControllerTests {
	private final DataSource dataSource = mock(DataSource.class);
	private final Connection connection = mock(Connection.class);
	private final Statement statement = mock(Statement.class);
	private final ResultSet result = mock(ResultSet.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() throws Exception {
		when(dataSource.getConnection()).thenReturn(connection);
		when(connection.createStatement()).thenReturn(statement);
		when(statement.executeQuery("SELECT 1")).thenReturn(result);
		mvc = MockMvcBuilders.standaloneSetup(new HealthCheckController(dataSource)).build();
	}

	@Test
	void runsSelectOneAndPreservesSuccessResponse() throws Exception {
		when(result.next()).thenReturn(true);
		when(result.getInt(1)).thenReturn(1);

		mvc.perform(get("/healthcheck"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(content().string("OK"));

		verify(statement).setQueryTimeout(2);
		verify(statement).executeQuery("SELECT 1");
		verify(result).close();
		verify(statement).close();
		verify(connection).close();
	}

	@Test
	void returnsServiceUnavailableWhenConnectionCannotBeObtained() throws Exception {
		when(dataSource.getConnection()).thenThrow(new SQLTimeoutException("private connection details"));

		expectUnavailable();
	}

	@Test
	void returnsServiceUnavailableOnQueryTimeoutAndClosesResources() throws Exception {
		when(statement.executeQuery("SELECT 1")).thenThrow(new SQLTimeoutException("private query details"));

		expectUnavailable();
		verify(statement).close();
		verify(connection).close();
	}

	@Test
	void returnsServiceUnavailableWhenQueryReturnsNoRows() throws Exception {
		expectUnavailable();
		verify(result).close();
	}

	private void expectUnavailable() throws Exception {
		mvc.perform(get("/healthcheck"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(content().string("DB_UNAVAILABLE"));
	}
}
