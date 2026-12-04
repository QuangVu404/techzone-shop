import com.sun.source.util.JavacTask;
import java.nio.file.*;
import java.util.*;
import javax.lang.model.element.*;
import javax.tools.*;

/** Read actual Java signatures with javac, including nested DTOs and record components. */
public class JavaContractInventory {
    static String quote(Object value) {
        return "\""+value.toString().replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r")+"\"";
    }
    static String json(Object value) {
        if(value instanceof Map<?,?> map)return "{"+String.join(",",map.entrySet().stream().map(e->quote(e.getKey())+":"+json(e.getValue())).toList())+"}";
        if(value instanceof Collection<?> list)return "["+String.join(",",list.stream().map(JavaContractInventory::json).toList())+"]";
        if(value instanceof Boolean || value instanceof Number)return value.toString();
        return value==null?"null":quote(value);
    }
    static void inspect(TypeElement type,Map<String,Object> result) {
        var methods=new ArrayList<Map<String,Object>>();
        for(Element e:type.getEnclosedElements())if(e instanceof ExecutableElement m && e.getKind()==ElementKind.METHOD) {
            methods.add(Map.of("name",m.getSimpleName().toString(),"returns",m.getReturnType().toString(),
                "visibility",m.getModifiers().contains(Modifier.PUBLIC)?"public":m.getModifiers().contains(Modifier.PROTECTED)?"protected":m.getModifiers().contains(Modifier.PRIVATE)?"private":"package",
                "static",m.getModifiers().contains(Modifier.STATIC),"parameters",m.getParameters().stream()
                    .map(p->Map.of("name",p.getSimpleName().toString(),"type",p.asType().toString())).toList()));
        }
        var fields=type.getRecordComponents().stream().map(c->Map.of("name",c.getSimpleName().toString(),"type",c.asType().toString())).toList();
        var literals=type.getEnclosedElements().stream().filter(e->e.getKind()==ElementKind.ENUM_CONSTANT).map(e->e.getSimpleName().toString()).toList();
        result.put(type.getQualifiedName().toString(),Map.of("kind",type.getKind().name(),"public",type.getModifiers().contains(Modifier.PUBLIC),
            "owner",type.getEnclosingElement() instanceof TypeElement owner?owner.getQualifiedName().toString():"",
            "interfaces",type.getInterfaces().stream().map(Object::toString).toList(),
            "fields",fields,"methods",methods,"literals",literals));
        for(Element e:type.getEnclosedElements())if(e instanceof TypeElement nested)inspect(nested,result);
    }
    public static void main(String[] args)throws Exception {
        var compiler=ToolProvider.getSystemJavaCompiler();var diagnostics=new DiagnosticCollector<JavaFileObject>();
        try(var files=compiler.getStandardFileManager(diagnostics,null,java.nio.charset.StandardCharsets.UTF_8);var paths=Files.walk(Path.of(args[0]))) {
            var sources=paths.filter(p->p.toString().endsWith(".java")).toList();
            String classpath=args[1];
            if(classpath.endsWith("*"))try(var jars=Files.list(Path.of(classpath.substring(0,classpath.length()-1)))) {
                classpath=String.join(java.io.File.pathSeparator,jars.filter(p->p.toString().endsWith(".jar")).map(p->p.toAbsolutePath().toString()).toList());
            }
            var task=(JavacTask)compiler.getTask(null,files,diagnostics,List.of("-proc:none","--release","21","-classpath",classpath),null,files.getJavaFileObjectsFromPaths(sources));
            task.parse();var elements=task.analyze();var result=new TreeMap<String,Object>();
            for(Element e:elements)if(e instanceof TypeElement type)inspect(type,result);
            var errors=diagnostics.getDiagnostics().stream().filter(d->d.getKind()==Diagnostic.Kind.ERROR).toList();
            if(!errors.isEmpty())throw new IllegalStateException(errors.toString());
            Files.writeString(Path.of(args[2]),json(result));
            System.out.println("Inspected "+sources.size()+" files / "+result.size()+" declared types with javac");
        }
    }
}
