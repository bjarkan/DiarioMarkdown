<?php

declare(strict_types=1);

namespace OCA\Diario\Controller;

use OCA\Diario\AppInfo\Application;
use OCP\AppFramework\Controller;
use OCP\AppFramework\Http;
use OCP\AppFramework\Http\DataResponse;
use OCP\AppFramework\Http\TemplateResponse;
use OCP\Files\File;
use OCP\Files\Folder;
use OCP\Files\IRootFolder;
use OCP\Files\NotFoundException;
use OCP\IRequest;
use OCP\Util;

class PageController extends Controller {
    private IRootFolder $rootFolder;
    private ?string $userId;

    private const MONTH_NAMES = [
        '01' => 'ene', '02' => 'feb', '03' => 'mar', '04' => 'abr',
        '05' => 'may', '06' => 'jun', '07' => 'jul', '08' => 'ago',
        '09' => 'sep', '10' => 'oct', '11' => 'nov', '12' => 'dic',
    ];

    public function __construct(
        IRequest $request,
        IRootFolder $rootFolder,
        ?string $userId
    ) {
        parent::__construct(Application::APP_ID, $request);
        $this->rootFolder = $rootFolder;
        $this->userId = $userId;
    }

    /**
     * @NoAdminRequired
     * @NoCSRFRequired
     */
    public function index(): TemplateResponse {
        Util::addScript(Application::APP_ID, 'main');
        Util::addStyle(Application::APP_ID, 'style');
        return new TemplateResponse(Application::APP_ID, 'main');
    }

    /**
     * Devuelve el contenido de /Diario/YYYY/mes/DD.md
     * @NoAdminRequired
     */
    public function getEntry(string $year, string $month, string $day): DataResponse {
        if (!$this->isValidDateParts($year, $month, $day) || $this->userId === null) {
            return new DataResponse(['error' => 'Fecha inválida'], Http::STATUS_BAD_REQUEST);
        }

        $monthSlug = self::MONTH_NAMES[$month];
        $dayPadded = str_pad($day, 2, '0', STR_PAD_LEFT);
        $path = "Diario/{$year}/{$monthSlug}/{$dayPadded}.md";

        try {
            $userFolder = $this->rootFolder->getUserFolder($this->userId);
            $node = $userFolder->get($path);
            if ($node instanceof File) {
                return new DataResponse([
                    'exists' => true,
                    'content' => $node->getContent(),
                    'path' => '/' . $path,
                ]);
            }
        } catch (NotFoundException $e) {
            // El archivo aún no existe
        }

        return new DataResponse([
            'exists' => false,
            'content' => '',
            'path' => '/' . $path,
        ]);
    }

    /**
     * Guarda el contenido en /Diario/YYYY/mes/DD.md creando las carpetas si no existen
     * @NoAdminRequired
     */
    public function saveEntry(string $year, string $month, string $day, string $content): DataResponse {
        if (!$this->isValidDateParts($year, $month, $day) || $this->userId === null) {
            return new DataResponse(['error' => 'Fecha inválida'], Http::STATUS_BAD_REQUEST);
        }

        $monthSlug = self::MONTH_NAMES[$month];
        $dayPadded = str_pad($day, 2, '0', STR_PAD_LEFT);

        try {
            $userFolder = $this->rootFolder->getUserFolder($this->userId);
            $diarioFolder = $this->getOrCreateFolder($userFolder, 'Diario');
            $yearFolder = $this->getOrCreateFolder($diarioFolder, $year);
            $monthFolder = $this->getOrCreateFolder($yearFolder, $monthSlug);

            $fileName = "{$dayPadded}.md";
            if ($monthFolder->nodeExists($fileName)) {
                $file = $monthFolder->get($fileName);
                if ($file instanceof File) {
                    $file->putContent($content);
                }
            } else {
                $monthFolder->newFile($fileName, $content);
            }

            return new DataResponse([
                'status' => 'ok',
                'path' => "/Diario/{$year}/{$monthSlug}/{$fileName}",
            ]);
        } catch (\Exception $e) {
            return new DataResponse(['error' => $e->getMessage()], Http::STATUS_INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * Devuelve la lista de días (ej: ["01", "18"]) que tienen notas en el mes solicitado
     * @NoAdminRequired
     */
    public function getMonthEntries(string $year, string $month): DataResponse {
        if (!preg_match('/^\d{4}$/', $year) || !isset(self::MONTH_NAMES[$month]) || $this->userId === null) {
            return new DataResponse(['days' => []]);
        }

        $monthSlug = self::MONTH_NAMES[$month];
        $path = "Diario/{$year}/{$monthSlug}";
        $daysWithEntries = [];

        try {
            $userFolder = $this->rootFolder->getUserFolder($this->userId);
            $folder = $userFolder->get($path);
            if ($folder instanceof Folder) {
                foreach ($folder->getDirectoryListing() as $node) {
                    if ($node instanceof File && preg_match('/^(\d{2})\.md$/', $node->getName(), $matches)) {
                        if ($node->getSize() > 0) {
                            $daysWithEntries[] = $matches[1];
                        }
                    }
                }
            }
        } catch (NotFoundException $e) {
            // La carpeta del mes aún no existe
        }

        return new DataResponse(['days' => $daysWithEntries]);
    }

    private function getOrCreateFolder(Folder $parent, string $name): Folder {
        if ($parent->nodeExists($name)) {
            $node = $parent->get($name);
            if ($node instanceof Folder) {
                return $node;
            }
        }
        return $parent->newFolder($name);
    }

    private function isValidDateParts(string $year, string $month, string $day): bool {
        return preg_match('/^\d{4}$/', $year) === 1
            && isset(self::MONTH_NAMES[$month])
            && preg_match('/^\d{1,2}$/', $day) === 1
            && (int)$day >= 1 && (int)$day <= 31;
    }
}
