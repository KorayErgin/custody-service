import java.nio.file.*;
import java.util.zip.ZipFile;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Build a self-contained read-only Swagger UI using a cached WebJar. */
class SwaggerPage {
    public static void main(String[] args) throws Exception {
        String v="5.30.1";
        var jar=Path.of(System.getProperty("user.home"),".m2/repository/org/webjars/swagger-ui",v,"swagger-ui-"+v+".jar");
        String base="META-INF/resources/webjars/swagger-ui/"+v+"/";
        try(var zip=new ZipFile(jar.toFile())){
            var css=new String(zip.getInputStream(zip.getEntry(base+"swagger-ui.css")).readAllBytes(),UTF_8);
            var js=new String(zip.getInputStream(zip.getEntry(base+"swagger-ui-bundle.js")).readAllBytes(),UTF_8);
            String spec=Files.readString(Path.of("openapi.json")).replace("<","\\u003c");
            var html="""
                <!doctype html><html lang="tr"><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; form-action 'none'; base-uri 'none'">
                <title>Trading Platform Custody Proxy · Swagger UI</title>
                <!-- Swagger UI 5.30.1 · SmartBear Software · Apache License 2.0 -->
                <style>CSS_SOURCE
                body{margin:0;background:#fafbfd}header{background:#11243a;color:white;font:600 15px system-ui}
                header div{max-width:1220px;margin:auto;padding:18px 24px;display:flex;justify-content:space-between;gap:16px;align-items:center}
                header span{font:13px system-ui;color:#b8e8dc}.swagger-ui .wrapper{max-width:1260px}
                .swagger-ui .info{margin:26px 0 16px}.swagger-ui .info .title{font-size:30px}
                .swagger-ui .scheme-container,.swagger-ui button.authorization__btn{display:none}
                .swagger-ui .opblock-tag{font-size:21px}.swagger-ui .filter-container{margin:10px auto}
                .swagger-ui .opblock .opblock-summary-path{font-size:14px}
                </style><header><div>Swagger UI &nbsp; / &nbsp; Trading platformu<span>Çevrimdışı · Salt okunur</span></div></header>
                <main id="swagger-ui"></main>
                <script>JS_SOURCE
                </script><script>
                const spec=SPEC_SOURCE;
                const sections=["Ağlar ve cüzdanlar","Transferler ve onaylar","Mutabakat","Dondurma ve çözme","Alarm ve denetim","Operasyon yönetimi"];
                spec.tags=sections.map(name=>({name}));
                for(const [path,methods] of Object.entries(spec.paths)){
                  const n=path.includes("operations")?5:path.includes("reconciliation")?2:path.includes("transfers")?1:path.includes("freeze")?3:/alerts|events/.test(path)?4:0;
                  for(const op of Object.values(methods))op.tags=[sections[n]];
                }
                SwaggerUIBundle({spec,dom_id:"#swagger-ui",validatorUrl:null,supportedSubmitMethods:[],
                  deepLinking:true,filter:true,displayOperationId:false,defaultModelsExpandDepth:0,
                  presets:[SwaggerUIBundle.presets.apis],layout:"BaseLayout"});
                </script></html>
                """.replace("CSS_SOURCE",css).replace("JS_SOURCE",js.replace("</script","<\\/script")).replace("SPEC_SOURCE",spec);
            Path out=Path.of(args[0]);
            Files.writeString(out,html);
            System.out.println(out.toAbsolutePath().normalize());
        }
    }
}
