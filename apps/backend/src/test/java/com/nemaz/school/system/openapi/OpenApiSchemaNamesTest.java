package com.nemaz.school.system.openapi;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.nemaz.school.IntegrationTest;
import io.swagger.v3.oas.annotations.media.Schema;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * springdoc names a component schema after the simple class name and silently keeps only one class per name. Two modules that
 * both expose a record called, say, {@code AssignmentView} therefore produce a contract in which one module's endpoints are typed
 * with the other module's shape, and the generated clients are wrong without any error. This test walks every type reachable from
 * a handler's return value or request body (records, their components, generic arguments, arrays) and fails when two different
 * classes would get the same schema name. Fix a failure by giving one of them its own name with {@code @Schema(name = "...")}.
 */
@IntegrationTest
class OpenApiSchemaNamesTest {

	private static final String ROOT = "com.nemaz.school.";

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping mappings;

	@Test
	void noTwoApiClassesShareASchemaName() {
		Map<String, Set<String>> byName = new TreeMap<>();
		Set<Class<?>> seen = new HashSet<>();
		for (HandlerMethod handler : this.mappings.getHandlerMethods().values()) {
			if (!handler.getBeanType().getName().startsWith(ROOT)) {
				continue;
			}
			walk(handler.getMethod().getGenericReturnType(), byName, seen);
			for (MethodParameter parameter : handler.getMethodParameters()) {
				if (parameter.hasParameterAnnotation(RequestBody.class)) {
					walk(parameter.getGenericParameterType(), byName, seen);
				}
			}
		}
		List<String> clashes = new ArrayList<>();
		byName.forEach((name, classes) -> {
			if (classes.size() > 1) {
				clashes.add(name + " <- " + classes);
			}
		});
		assertThat(clashes).as("schema names used by more than one class (give one @Schema(name = ...))").isEmpty();
		assertThat(seen).as("the walk found the API types").isNotEmpty();
	}

	private static void walk(Type type, Map<String, Set<String>> byName, Set<Class<?>> seen) {
		if (type instanceof ParameterizedType parameterized) {
			walk(parameterized.getRawType(), byName, seen);
			for (Type argument : parameterized.getActualTypeArguments()) {
				walk(argument, byName, seen);
			}
			return;
		}
		if (type instanceof WildcardType wildcard) {
			for (Type bound : wildcard.getUpperBounds()) {
				walk(bound, byName, seen);
			}
			return;
		}
		if (type instanceof GenericArrayType array) {
			walk(array.getGenericComponentType(), byName, seen);
			return;
		}
		if (!(type instanceof Class<?> type0)) {
			return; // a type variable: its actual argument is walked where it is bound
		}
		if (type0.isArray()) {
			walk(type0.getComponentType(), byName, seen);
			return;
		}
		if (!type0.getName().startsWith(ROOT) || type0.isEnum() || !seen.add(type0)) {
			return; // enums are inlined; framework and JDK types are not ours
		}
		byName.computeIfAbsent(schemaName(type0), (k) -> new TreeSet<>()).add(type0.getName());
		if (type0.isRecord()) {
			for (RecordComponent component : type0.getRecordComponents()) {
				walk(component.getGenericType(), byName, seen);
			}
			return;
		}
		for (Class<?> c = type0; c != null && c.getName().startsWith(ROOT); c = c.getSuperclass()) {
			for (Field field : c.getDeclaredFields()) {
				if (!Modifier.isStatic(field.getModifiers())) {
					walk(field.getGenericType(), byName, seen);
				}
			}
		}
	}

	private static String schemaName(Class<?> type) {
		Schema schema = type.getAnnotation(Schema.class);
		return (schema != null && !schema.name().isBlank()) ? schema.name() : type.getSimpleName();
	}

}
