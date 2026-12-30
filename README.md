# Generador de Javadoc para Maven

Plugin Maven, basado en JavaParser, que inserta plantillas Javadoc en los
archivos Java que todavía no tienen documentación. No interpreta la lógica de
negocio: utiliza marcadores TODO para completar a mano.

No es un plugin oficial de Apache.

## 1. Requisitos

- Java 21 o posterior para ejecutar Maven.
- Maven 3.6.3 o posterior.

El plugin está publicado en Maven Central con las coordenadas
`org.gjsoft.java.maven:javadoc-generator-maven-plugin:1.0.0`, así que no hace falta
instalar nada: Maven lo descarga la primera vez que se invoca.

### Compilar desde el código fuente

Para compilarlo hace falta un JDK 21 (no basta con un JRE). Abre una terminal en la
carpeta que contiene este pom.xml:

```bash
mvn clean install
```

Las dependencias, entre ellas el POM padre `org.gjsoft.java.maven:gjs-java-maven-parent`,
se descargan de Maven Central.

### Licencia

GNU General Public License, versión 3. Ver el fichero LICENSE.
La licencia afecta al código del plugin, no a los proyectos en los que se ejecuta ni
a los comentarios que inserta en ellos.

## 2. Ejecutar sin modificar el POM del proyecto destino

Abre una terminal en la raíz del proyecto que quieres documentar.
Primero, confirma o guarda tus cambios actuales en Git. Después ejecuta la
simulación, que informa de los archivos y del número de comentarios sin escribirlos:

```bash
mvn org.gjsoft.java.maven:javadoc-generator-maven-plugin:1.0.0:generate -Djavadocgen.dryRun=true
```

Para insertar los comentarios:

```bash
mvn org.gjsoft.java.maven:javadoc-generator-maven-plugin:1.0.0:generate
```

Revisa los cambios con:

```bash
git diff
```

Si lo ejecutas de nuevo, no debería insertar comentarios duplicados.
El objetivo no está enlazado a ninguna fase de compilación o instalación:
solo se ejecuta cuando lo invocas expresamente.

## 3. Ejecutar con el nombre corto

En el POM del proyecto destino (en el POM padre si es multimódulo), declara:

```xml
<build>
    <plugins>
        <plugin>
            <groupId>org.gjsoft.java.maven</groupId>
            <artifactId>javadoc-generator-maven-plugin</artifactId>
            <version>1.0.0</version>
        </plugin>
    </plugins>
</build>
```

Entonces puedes usar:

```bash
mvn javadoc-generator:generate -Djavadocgen.dryRun=true
mvn javadoc-generator:generate
```

## 4. Opciones

Todas las propiedades se pueden usar desde línea de comandos. Por ejemplo:

```bash
mvn javadoc-generator:generate -Djavadocgen.includeNonPublicMethods=true -Djavadocgen.includeTests=true
```

| Propiedad | Valor predeterminado | Efecto |
| --- | --- | --- |
| javadocgen.dryRun | false | Si es true, no modifica archivos. |
| javadocgen.includeFields | true | Incluye campos de cualquier visibilidad y constantes enum. |
| javadocgen.includeNonPublicMethods | false | Si es true, incluye métodos y constructores no públicos. |
| javadocgen.includeTests | false | Incluye también los fuentes de pruebas. |
| javadocgen.failOnParseError | true | Si es false, avisa y omite archivos no analizables. |
| javadocgen.skip | false | Omite el objetivo en el módulo. |
| javadocgen.encoding | project.build.sourceEncoding o UTF-8 | Codificación de lectura y escritura. |
| javadocgen.sourceDirectory | project.build.sourceDirectory | Directorio de fuentes principal. |
| javadocgen.testSourceDirectory | project.build.testSourceDirectory | Directorio de fuentes de pruebas. |

Los parámetros también se pueden declarar dentro de configuration del plugin
usando el nombre sin el prefijo javadocgen (por ejemplo, includeFields).

## 5. Qué genera

Ejemplo de entrada:

```java
public class Servicio {
    public String ejecutar(String nombre) {
        return nombre;
    }
}
```

Resultado:

```java
/**
 * TODO: Documentar Servicio.
 */
public class Servicio {
    /**
     * TODO: Documentar ejecutar.
     *
     * @param nombre TODO: Documentar el parametro.
     * @return TODO: Documentar el resultado.
     */
    public String ejecutar(String nombre) {
        return nombre;
    }
}
```

El generador incluye:

- Clases, interfaces, enumeraciones, records, anotaciones y tipos miembro anidados.
- Métodos y constructores públicos (incluidos los métodos implícitamente públicos de interfaces).
- Campos, constantes y valores de enumeración, salvo que se desactive includeFields.
- Etiquetas @param para parámetros y parámetros de tipo; @return para métodos no void;
  @throws para excepciones declaradas en la firma.
- Javadoc convencional antes de las anotaciones, cuando las hay.

Los comentarios Javadoc existentes se dejan intactos, incluso incompletos.
No inventa miembros, ni añade constructores implícitos. JavaParser identifica las
declaraciones y el plugin inserta texto en las posiciones originales sin reimprimir
todo el AST. Conserva los demás caracteres, los saltos de línea y la codificación
en los archivos admitidos. Los archivos que no requieren cambios no se escriben.

## 6. Proyectos multimódulo

Lanza el comando en el POM raíz: Maven ejecuta el objetivo por cada módulo del
reactor. Cada ejecución busca los archivos del directorio de fuentes de ese módulo.
No es necesario definir el plugin por separado en cada hijo si se usa la llamada
con coordenadas completas o la declaración heredada en el padre.

Para seleccionar módulos:

```bash
mvn -pl modulo-api javadoc-generator:generate -Djavadocgen.dryRun=true
```

El objetivo es seguro en builds paralelos (`mvn -T`): cada módulo trabaja solo
sobre sus propios fuentes.

## 7. Alcance y cautelas

- Por defecto solo examina los fuentes principales configurados por Maven. No
  analiza automáticamente otros directorios incorporados al build por otros plugins.
- No sigue enlaces simbólicos en los directorios recorridos. No modifica
  package-info.java ni module-info.java, ni analiza miembros de tipos locales o anónimos.
- Cualquier error hace fallar el build. La única excepción son los fuentes que
  JavaParser no puede analizar cuando failOnParseError=false: se omiten con un aviso.
  Una codificación que no reproduce los bytes originales, un archivo de solo lectura
  o una posición no verificable son siempre un error, aunque failOnParseError=false.
- Todo el módulo se analiza antes de escribir ningún archivo, así que un error de
  análisis no deja el módulo a medias. Esto no supone una transacción global para
  todo el reactor o para fallos de escritura: módulos o archivos anteriores podrían
  haberse modificado.
- Cada archivo se escribe primero en un temporal `.javadocgen-*.tmp`, en la misma
  carpeta, y después reemplaza al original. Si la ejecución se interrumpe, el temporal
  puede quedarse ahí. La siguiente ejecución avisa de él, pero no lo borra.
- Si un comentario hay que insertarlo en mitad de una línea (varias declaraciones en
  la misma línea), baja a una línea nueva con un nivel más de sangría. Para ese nivel
  usa un tabulador si el fuente sangra con tabuladores y cuatro espacios si no.
- Un comentario `/** ... */` justo antes de una declaración (por ejemplo, una cabecera
  de licencia antes de la clase) cuenta como Javadoc, y esa declaración no recibe
  plantilla. Un comentario vacío `/**/` no cuenta.
- Los textos son plantillas TODO, no documentación semántica. Completa los
  comentarios conforme a los estándares de tu proyecto.
- Usa una rama o copia de seguridad y revisa git diff antes de confirmar.

## 8. Pruebas

```bash
mvn test
```

Las pruebas JUnit comprueban entre otros casos: comentarios existentes, inserción
antes de anotaciones, parámetros genéricos, constructores, records, interfaces,
enumeraciones, métodos privados, cadenas, CRLF, BOM, tabulaciones, sangría de las
inserciones en mitad de línea, comentarios vacíos, modo simulación, codificación
ISO-8859-1 y codificación incorrecta, errores de análisis, archivos de solo lectura,
temporales abandonados y ejecuciones repetidas.

Para generar HTML después de completar las plantillas, puedes utilizar el plugin
oficial de Apache:

```bash
mvn javadoc:javadoc
```

El objetivo oficial javadoc:fix también permite añadir/corregir Javadoc, pero
puede modificar comentarios ya existentes. Este generador está pensado para
limitarse a insertar las plantillas faltantes.
