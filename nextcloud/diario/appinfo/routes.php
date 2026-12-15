<?php

return [
    'routes' => [
        ['name' => 'page#index', 'url' => '/', 'verb' => 'GET'],
        ['name' => 'page#getEntry', 'url' => '/api/entry', 'verb' => 'GET'],
        ['name' => 'page#saveEntry', 'url' => '/api/entry', 'verb' => 'POST'],
        ['name' => 'page#getMonthEntries', 'url' => '/api/month', 'verb' => 'GET'],
    ]
];
