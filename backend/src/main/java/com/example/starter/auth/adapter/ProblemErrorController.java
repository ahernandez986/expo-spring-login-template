package com.example.starter.auth.adapter;

import java.net.URI;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Answers the errors that Spring MVC does not handle, such as unexpected exceptions and filter
 * errors, with Problem Details. It never includes the message of the exception.
 */
@RestController
class ProblemErrorController implements ErrorController {

	/** Request attribute with the type of the problem, for the errors that the app tells apart. */
	static final String TYPE = ProblemErrorController.class.getName() + ".type";

	@RequestMapping("/error")
	ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
		// Without the attribute, a client called this path directly.
		int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer code ? code
				: HttpStatus.NOT_FOUND.value();
		ProblemDetail problem = ProblemDetail.forStatus(status);
		if (request.getAttribute(TYPE) instanceof URI type) {
			problem.setType(type);
		}
		return ResponseEntity.status(status)
			.contentType(MediaType.APPLICATION_PROBLEM_JSON)
			.body(problem);
	}

}
