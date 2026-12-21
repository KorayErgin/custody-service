package studio.custody.core;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Expose only catalog constants. Never serialize exception details or provider messages. */
@RestControllerAdvice
final class ErrorAdvice {
    @ExceptionHandler(Exception.class)
    ResponseEntity<CustodyError.Body> handle(Exception failure){
        if(failure instanceof ResponseStatusException e){
            var error=CustodyError.of(e.getReason());
            if(error!=CustodyError.INTERNAL && error.blocking() && e.getStatusCode().isError())
                return ResponseEntity.status(e.getStatusCode()).body(error.body());
            return ResponseEntity.internalServerError().body(CustodyError.INTERNAL.body());
        }
        if(failure instanceof AccessDeniedException)
            return ResponseEntity.status(403).body("MFA_REQUIRED".equals(failure.getMessage())
                    ?CustodyError.MFA_REQUIRED.body():CustodyError.ROLE.body());
        if(failure instanceof HttpMessageNotReadableException)
            return ResponseEntity.badRequest().body(CustodyError.INVALID_JSON.body());
        if(failure instanceof ErrorResponse e && e.getStatusCode().is4xxClientError()){
            int status=e.getStatusCode().value();
            var error=switch(status){
                case 404 -> CustodyError.NOT_FOUND;
                case 405 -> CustodyError.METHOD_NOT_ALLOWED;
                case 406 -> CustodyError.NOT_ACCEPTABLE;
                case 415 -> CustodyError.JSON_ONLY;
                default -> CustodyError.FIELDS;
            };
            return ResponseEntity.status(status).body(error.body());
        }
        return ResponseEntity.internalServerError().body(CustodyError.INTERNAL.body());
    }
}
