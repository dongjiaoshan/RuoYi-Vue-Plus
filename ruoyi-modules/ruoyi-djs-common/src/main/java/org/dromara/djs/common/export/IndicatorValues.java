package org.dromara.djs.common.export;

import java.beans.Introspector;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把统计 VO（类或 record）转成字段名到原始值的映射，保留数值类型，供写 Excel 数字单元格。
 * 字段之外，无参的 {@code getX()}/{@code isX()} 派生值（接口 JSON 里同样会出现）也按属性名收入。
 */
public final class IndicatorValues {

    private IndicatorValues() {
    }

    public static Map<String, Object> of(Object source) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (source == null) {
            return values;
        }
        if (source instanceof Map<?, ?> map) {
            map.forEach((key, value) -> values.put(String.valueOf(key), value));
            return values;
        }
        Class<?> type = source.getClass();
        try {
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    values.put(component.getName(), component.getAccessor().invoke(source));
                }
            } else {
                for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field field : c.getDeclaredFields()) {
                        if (Modifier.isStatic(field.getModifiers()) || values.containsKey(field.getName())) {
                            continue;
                        }
                        field.setAccessible(true);
                        values.put(field.getName(), field.get(source));
                    }
                }
            }
            for (Method method : type.getMethods()) {
                String property = property(method);
                if (property != null && !values.containsKey(property)) {
                    values.put(property, method.invoke(source));
                }
            }
            return values;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("读取统计字段失败：" + type.getName(), e);
        }
    }

    private static String property(Method method) {
        if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 0
            || method.getReturnType() == void.class || method.getDeclaringClass() == Object.class) {
            return null;
        }
        String name = method.getName();
        if (name.startsWith("get") && name.length() > 3) {
            return Introspector.decapitalize(name.substring(3));
        }
        if (name.startsWith("is") && name.length() > 2
            && (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class)) {
            return Introspector.decapitalize(name.substring(2));
        }
        return null;
    }
}
