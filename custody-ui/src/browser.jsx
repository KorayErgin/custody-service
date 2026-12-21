import {createRoot} from 'react-dom/client';
import {flushSync} from 'react-dom';
import {Side,Bar,Page} from './console.jsx';
import '../app.css';
import './theme.css';

const [side,bar,main]=['side','bar','main'].map(id=>createRoot(document.getElementById(id)));
window.mountConsole = model=>flushSync(()=>{
  side.render(<Side {...model}/>);
  bar.render(<Bar {...model}/>);
  main.render(<Page key={model.page} {...model}/>);
});
require('../app.js');
