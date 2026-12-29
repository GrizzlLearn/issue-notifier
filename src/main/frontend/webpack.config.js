const fs = require('fs');
const path = require('path');
const webpack = require('webpack');
const TerserPlugin = require('terser-webpack-plugin');

// WRM.require принимает полный ключ ресурса. При сборке через SDK ключ передаёт frontend-maven-plugin.
// При локальном запуске читаем те же координаты из pom.xml, чтобы оба режима обращались к одному
// плагину.
function pluginKeyFromPom() {
  const pom = fs.readFileSync(path.resolve(__dirname, '../../../pom.xml'), 'utf8');
  const head = pom.slice(0, pom.indexOf('</version>'));
  const groupId = head.match(/<groupId>([^<]+)<\/groupId>/)[1];
  const artifactId = head.match(/<artifactId>([^<]+)<\/artifactId>/)[1];
  return `${groupId}.${artifactId}`;
}

const PLUGIN_KEY = process.env.PLUGIN_KEY || pluginKeyFromPom();

module.exports = {
  entry: {
    // Этот файл Jira подключает на каждой странице. Оставляем в нём только загрузчик, а код диалога
    // запрашиваем при первом нажатии.
    'user-nav': './src/user/nav.js',
    'user-settings': './src/user/index.jsx',
    'admin-settings': './src/admin/index.jsx',
  },
  output: {
    // Суффикс .min.js отключает повторное сжатие средствами AMPS. Его Closure Compiler может отклонить
    // современный синтаксис, который сохраняет Terser.
    path: path.resolve(__dirname, '../resources/js'),
    filename: '[name].min.js',
    uniqueName: 'issueNotifier',
    chunkFilename: '[name].min.js?v=[contenthash:8]',
  },
  module: {
    rules: [
      {
        test: /(?:README\.md|notification-flow\.svg)$/,
        type: 'asset/resource',
        // Дескриптор Jira требует постоянных имён файлов. Хеш содержимого в адресе ресурса позволяет
        // обновить кеш браузера после изменения файла.
        generator: { filename: '[name][ext]?v=[contenthash:8]', publicPath: '' },
      },
      {
        test: /\.jsx?$/,
        exclude: /node_modules/,
        use: 'babel-loader',
      },
    ],
  },
  resolve: {
    extensions: ['.js', '.jsx'],
  },
  plugins: [
    new webpack.DefinePlugin({ __PLUGIN_KEY__: JSON.stringify(PLUGIN_KEY) }),
  ],
  optimization: {
    splitChunks: {
      cacheGroups: {
        react: {
          test: /[\\/]node_modules[\\/](react|react-dom|scheduler|object-assign)[\\/]/,
          name: 'notifier-react',
          chunks: 'initial',
          enforce: true,
        },
      },
    },
    minimizer: [
      // Отдельные файлы лицензий попали бы в каталог ресурсов JAR рядом со скриптами. Отключаем создание
      // этих файлов при сжатии.
      new TerserPlugin({ extractComments: false }),
    ],
  },
};
