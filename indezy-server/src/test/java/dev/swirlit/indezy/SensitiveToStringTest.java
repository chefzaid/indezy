package dev.swirlit.indezy;

import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.dto.AdminDtos;
import dev.swirlit.indezy.dto.ContactDto;
import dev.swirlit.indezy.dto.FreelanceDto;
import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.LoginResponse;
import dev.swirlit.indezy.dto.PasswordChangeRequestDto;
import dev.swirlit.indezy.dto.RegisterRequest;
import dev.swirlit.indezy.dto.TwoFactorCodeRequest;
import dev.swirlit.indezy.dto.TwoFactorSetupDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spring MVC logs request and response bodies at DEBUG through their {@code toString}, which Lombok's {@code @Data}
 * generates with every field. Every class of the dto and model packages that holds a password (or its hash), a token, a
 * two-factor secret or code, a backup code or an API key must print none of them; such a class and the classes nested in
 * it (the auth requests and responses, the account entities) must not print the email or name of the account either,
 * nor may any class holding a person's email or phone (the contact, workspace and profile bodies) print who they are.
 */
class SensitiveToStringTest {

    private static final List<String> SCANNED_PACKAGES = List.of("dev.swirlit.indezy.dto", "dev.swirlit.indezy.model");
    private static final List<String> RECORD_PACKAGES = List.of(
        "dev.swirlit.indezy.admin", "dev.swirlit.indezy.ai", "dev.swirlit.indezy.config",
        "dev.swirlit.indezy.controller", "dev.swirlit.indezy.exception", "dev.swirlit.indezy.mail",
        "dev.swirlit.indezy.mapper", "dev.swirlit.indezy.media", "dev.swirlit.indezy.pdf",
        "dev.swirlit.indezy.push", "dev.swirlit.indezy.realtime", "dev.swirlit.indezy.scraping",
        "dev.swirlit.indezy.security", "dev.swirlit.indezy.service", "dev.swirlit.indezy.simulator",
        "dev.swirlit.indezy.tax", "dev.swirlit.indezy.util", "dev.swirlit.indezy.validation");
    /** A bare {@code code} is the two-factor code of a request; a qualified one, such as a postal code, is not a secret. */
    private static final Pattern SECRET_FIELD =
        Pattern.compile("(?i)code|p256dh|auth|.*(password|secret|token|totp|otpauth|backupcode|recoverycode|apikey).*");
    private static final Set<String> IDENTITY_FIELDS = Set.of("email", "phone", "firstName", "lastName", "fullName", "address");
    /** A person's contact, tax or banking details: a class holding one holds personal/financial data. */
    private static final Pattern CONTACT_FIELD = Pattern.compile(
        "(?i).*(emails?|phone|iban|bic|siret|siren|vatnumber|recipientname|consultantname|authorname|" +
        "freelancername|contactnames?|clientname|companyname|legalname|partnername|validatornames?|" +
        "validatorcontactname|employer|handle|postalcode)$");

    @Test
    void scan_ShouldFindEveryClassHoldingASecretOrNestedInOne() {
        assertThat(sensitiveClasses()).contains(LoginRequest.class, RegisterRequest.class, PasswordChangeRequestDto.class,
            TwoFactorSetupDto.class, TwoFactorCodeRequest.class, LoginResponse.class, LoginResponse.UserInfo.class, User.class,
            Freelance.class, ActivityReportLinkDto.class, ActivityReport.class, ContactDto.class, FreelanceDto.class, UserDto.class,
            Contact.class, AdminDtos.Account.class, dev.swirlit.indezy.push.PushDtos.Keys.class);
    }

    @Test
    void toString_ShouldPrintNeitherTheSecretsNorTheIdentity() throws ReflectiveOperationException {
        List<String> leaks = new ArrayList<>();
        for (Class<?> type : sensitiveClasses()) {
            List<Field> fields = protectedFields(type);
            Object instance = type.isRecord() ? sampleRecord(type, fields) : sampleClass(type, fields);
            if (!type.isRecord()) {
                for (Field field : fields) {
                    ReflectionUtils.makeAccessible(field);
                    field.set(instance, sample(field));
                }
            }
            String printed = instance.toString();
            List<String> printedFields = fields.stream().filter(field -> printed.contains(sampleValue(field))).map(Field::getName).toList();
            if (!printedFields.isEmpty()) {
                leaks.add(type.getName() + " prints " + printedFields);
            }
        }
        assertThat(leaks).isEmpty();
    }

    private static List<Class<?>> sensitiveClasses() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((reader, factory) -> true);
        List<Class<?>> result = new ArrayList<>();
        SCANNED_PACKAGES.stream()
            .flatMap(basePackage -> scanner.findCandidateComponents(basePackage).stream())
            .<Class<?>>map(definition -> ClassUtils.resolveClassName(definition.getBeanClassName(), null))
            .filter(type -> !type.getSimpleName().endsWith("Builder") && !protectedFields(type).isEmpty())
            .forEach(result::add);
        RECORD_PACKAGES.stream()
            .flatMap(basePackage -> scanner.findCandidateComponents(basePackage).stream())
            .<Class<?>>map(definition -> ClassUtils.resolveClassName(definition.getBeanClassName(), null))
            .filter(type -> type.isRecord() && !protectedFields(type).isEmpty())
            .forEach(result::add);
        return result;
    }

    /**
     * The secret fields of the class, plus its identity fields when it or its enclosing class holds a secret, or when it
     * holds a person's contact details.
     */
    private static List<Field> protectedFields(Class<?> type) {
        boolean hidesIdentity = holdsSecrets(type) || (type.getEnclosingClass() != null && holdsSecrets(type.getEnclosingClass())) ||
            textFields(type).stream().anyMatch(SensitiveToStringTest::isContact);
        return textFields(type).stream()
            .filter(field -> isSecret(type, field) || isContact(field) || (hidesIdentity && IDENTITY_FIELDS.contains(field.getName())))
            .toList();
    }

    private static boolean isContact(Field field) {
        return CONTACT_FIELD.matcher(field.getName()).matches();
    }

    private static boolean holdsSecrets(Class<?> type) {
        return textFields(type).stream().anyMatch(field -> isSecret(type, field));
    }

    private static boolean isSecret(Class<?> owner, Field field) {
        if ("code".equalsIgnoreCase(field.getName()) &&
            (owner.getPackageName().startsWith("dev.swirlit.indezy.simulator") || owner.getPackageName().startsWith("dev.swirlit.indezy.util"))) {
            return false;
        }
        return SECRET_FIELD.matcher(field.getName()).matches();
    }

    /** Instance fields that hold text or a list of it, declared or inherited; a date or flag such as lastPasswordChange holds no secret. */
    private static List<Field> textFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        ReflectionUtils.doWithFields(type, fields::add, field -> !Modifier.isStatic(field.getModifiers()) &&
            (field.getType() == String.class || field.getType().isAssignableFrom(ArrayList.class)));
        return fields;
    }

    private static Object sampleClass(Class<?> type, List<Field> fields) throws ReflectiveOperationException {
        try {
            return ReflectionUtils.accessibleConstructor(type).newInstance();
        } catch (NoSuchMethodException ignored) {
            java.lang.reflect.Constructor<?> ctor = Arrays.stream(type.getDeclaredConstructors())
                .min(java.util.Comparator.comparingInt(java.lang.reflect.Constructor::getParameterCount))
                .orElseThrow();
            ctor.setAccessible(true);
            Class<?>[] paramTypes = ctor.getParameterTypes();
            Object[] args = new Object[paramTypes.length];
            for (int i = 0; i < paramTypes.length; i++) {
                if (paramTypes[i].isPrimitive()) {
                    args[i] = Array.get(Array.newInstance(paramTypes[i], 1), 0);
                } else if (paramTypes[i] == List.class || paramTypes[i] == java.util.Collection.class) {
                    args[i] = List.of();
                } else if (paramTypes[i] == Set.class) {
                    args[i] = Set.of();
                } else if (paramTypes[i] == java.util.Map.class) {
                    args[i] = java.util.Map.of();
                }
            }
            return ctor.newInstance(args);
        }
    }

    /** A record built with the sample values of its protected components, and nothing (zero, false) in the others. */
    private static Object sampleRecord(Class<?> type, List<Field> fields) throws ReflectiveOperationException {
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new);
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            String name = components[i].getName();
            Field field = fields.stream().filter(candidate -> candidate.getName().equals(name)).findFirst().orElse(null);
            if (field != null) {
                values[i] = sample(field);
            } else if (types[i].isPrimitive()) {
                values[i] = Array.get(Array.newInstance(types[i], 1), 0);
            } else if (types[i] == List.class || types[i] == java.util.Collection.class) {
                values[i] = List.of();
            } else if (types[i] == Set.class) {
                values[i] = Set.of();
            } else if (types[i] == java.util.Map.class) {
                values[i] = java.util.Map.of();
            } else {
                values[i] = null;
            }
        }
        return ReflectionUtils.accessibleConstructor(type, types).newInstance(values);
    }

    private static Object sample(Field field) {
        String value = sampleValue(field);
        return field.getType() == String.class ? value : new ArrayList<>(List.of(value));
    }

    private static String sampleValue(Field field) {
        return "sensitive-" + field.getName() + "-value";
    }
}
