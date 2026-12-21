const fs=require("node:fs");
const esbuild=require("esbuild");
fs.rmSync("dist",{recursive:true,force:true});
fs.mkdirSync("dist");
fs.copyFileSync("index.html","dist/index.html");
esbuild.buildSync({
  entryPoints:{console:"src/browser.jsx"},bundle:true,minify:true,legalComments:"external",
  outdir:"dist",assetNames:"[name]-[hash]",loader:{".woff2":"file"},
  define:{"process.env.NODE_ENV":'"production"'},target:["es2022"],jsx:"automatic"
});
fs.copyFileSync("node_modules/@fontsource-variable/inter/LICENSE","dist/inter-license.txt");
